package com.aiinquiry.agent.service;

import com.aiinquiry.agent.dto.AgentPreviewRequest;
import com.aiinquiry.agent.dto.AgentPreviewVO;
import com.aiinquiry.agent.dto.AgentPromptSaveRequest;
import com.aiinquiry.agent.dto.AgentPromptVO;
import com.aiinquiry.agent.dto.AgentStepSaveRequest;
import com.aiinquiry.agent.dto.AgentStepVO;
import com.aiinquiry.agent.dto.AgentVO;
import com.aiinquiry.agent.dto.AgentWorkflowSaveRequest;
import com.aiinquiry.agent.entity.AgentPrompt;
import com.aiinquiry.agent.entity.AgentStep;
import com.aiinquiry.agent.entity.AgentWorkflow;
import com.aiinquiry.agent.llm.LlmClient;
import com.aiinquiry.agent.mapper.AgentPromptMapper;
import com.aiinquiry.agent.mapper.AgentStepMapper;
import com.aiinquiry.agent.mapper.AgentWorkflowMapper;
import com.aiinquiry.common.BizException;
import com.aiinquiry.intent.entity.Intent;
import com.aiinquiry.intent.mapper.IntentMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 意图工作流。一个二级意图一份，步骤固定、可开关、可改参数，每步下挂提示词。
 */
@Service
@RequiredArgsConstructor
public class AgentService {

    /** 三段固定 */
    public static final List<String> STAGES = List.of("入口", "循环", "收尾");

    /** 步骤类型固定 */
    public static final List<String> STEP_TYPES = List.of("模型", "本地", "查表", "规则", "输出");

    /** 出错处理固定 */
    public static final List<String> FAIL_MODES = List.of("中断", "降级");

    /** 任务完成口径（业务出口）可选项。止损项不在这里，见 MAX_ROUNDS/TIMEOUT/LLM_FAILURES 的固定生效逻辑 */
    public static final List<String> EXIT_OPTIONS = List.of("缺口清零", "只余一个候选");

    /** 止损项的默认值与上下限：轮次 / 超时（秒） / 连续模型失败（次） */
    public static final int DEFAULT_MAX_ROUNDS = 5;
    public static final int DEFAULT_TIMEOUT_SECONDS = 120;
    public static final int DEFAULT_MAX_LLM_FAILURES = 3;

    /** 意图未命中时回给患者的话。患者可见，所以写成人话，不是「否」这种内部分支值 */
    public static final String DEFAULT_FALLBACK_REPLY =
            "抱歉，我没太理解您的意思。我是中医辨证问诊助手，只能回答与身体不适相关的问题。您的情况建议转人工咨询，由医生为您解答。";

    /** 循环段每轮都带的状态，入口段也能用 */
    private static final List<String> LOOP_STATE = List.of("{{上一轮回答}}", "{{已问问题}}");

    private final AgentWorkflowMapper workflowMapper;
    private final AgentStepMapper stepMapper;
    private final AgentPromptMapper promptMapper;
    private final IntentMapper intentMapper;
    private final LlmClient llmClient;

    /** 试运行用的示例值：占位符不在请求里给的时候，用它兜住，免得提示词跑起来是一片空白 */
    private static final Map<String, String> SAMPLES = new LinkedHashMap<>();

    static {
        SAMPLES.put("{{患者原话}}", "我最近总是失眠，晚上翻来覆去睡不着，白天浑身没劲");
        SAMPLES.put("{{意图名称}}", "辨证问诊");
        SAMPLES.put("{{上一轮回答}}", "容易心慌，不心烦，也不反酸");
        SAMPLES.put("{{已问问题}}", "您平时容易心烦发火、容易心慌吗？");
        SAMPLES.put("{{语义单元}}", "【1】翻来覆去睡不着（原文第 4 到 11 字）\n【2】浑身没劲（原文第 12 到 16 字）");
        SAMPLES.put("{{已采症状}}", "S006 入睡困难、S009 神疲乏力、S016 食欲不振、S014 口苦");
        SAMPLES.put("{{否定症状}}", "无");
        SAMPLES.put("{{症状选项}}", "表现: S006 入睡困难 / S007 容易早醒 / S009 神疲乏力 / S014 口苦 / S011 头晕");
        SAMPLES.put("{{已选选项}}", "性质: 胀痛");
        SAMPLES.put("{{候选证候}}", "Z057 心脾两虚证 40 分，缺 心悸\nZ020 心火亢盛证 30 分，缺 无");
        SAMPLES.put("{{候选疾病}}", "D014 失眠障碍");
        SAMPLES.put("{{待问模板}}", "入睡困难还是容易早醒？/ 白天有没有觉得困倦乏力？");
        SAMPLES.put("{{缺口清单}}", "心悸");
        SAMPLES.put("{{本轮追问}}", "您平时容易心慌吗？");
        SAMPLES.put("{{结论档位}}", "候选");
        SAMPLES.put("{{排除项}}", "Z020 心火亢盛证（患者否认心烦）");
        SAMPLES.put("{{结论文字}}", "心脾两虚，治以补益心脾");
        SAMPLES.put("{{治法建议}}", "补益心脾");
        SAMPLES.put("{{报告}}", "（报告正文）");
    }

    // ---------------------------------------------------------------- 查询

    public AgentVO get(Integer intentId) {
        Intent intent = requireLevel2(intentId);
        AgentWorkflow wf = workflowMapper.selectOne(new LambdaQueryWrapper<AgentWorkflow>()
                .eq(AgentWorkflow::getIntentId, intentId));
        if (wf == null) {
            wf = initWorkflow(intent);
        }
        return toVO(wf, intent);
    }

    // ---------------------------------------------------------------- 工作流配置

    @Transactional
    public AgentVO saveWorkflow(Integer intentId, AgentWorkflowSaveRequest req) {
        Intent intent = requireLevel2(intentId);
        AgentWorkflow wf = workflowMapper.selectOne(new LambdaQueryWrapper<AgentWorkflow>()
                .eq(AgentWorkflow::getIntentId, intentId));
        if (wf == null) {
            wf = initWorkflow(intent);
        }
        if (req.getMaxRounds() != null) {
            if (req.getMaxRounds() < 1 || req.getMaxRounds() > 10) {
                throw BizException.badRequest("最多轮次只能在 1 ~ 10 圈之间");
            }
            wf.setMaxRounds(req.getMaxRounds());
        }
        if (req.getExitConditions() != null) {
            wf.setExitConditions(checkExit(req.getExitConditions()));
        }
        if (req.getFallbackReply() != null) {
            String reply = req.getFallbackReply().trim();
            if (reply.isEmpty()) {
                throw BizException.badRequest("意图未命中的兜底话术不能为空，否则患者发来无关内容会收不到任何回复");
            }
            if (reply.length() > 300) {
                throw BizException.badRequest("兜底话术最长 300 字");
            }
            wf.setFallbackReply(reply);
        }
        if (req.getTimeoutSeconds() != null) {
            if (req.getTimeoutSeconds() < 30 || req.getTimeoutSeconds() > 600) {
                throw BizException.badRequest("总耗时上限只能在 30 ~ 600 秒之间");
            }
            wf.setTimeoutSeconds(req.getTimeoutSeconds());
        }
        if (req.getMaxLlmFailures() != null) {
            if (req.getMaxLlmFailures() < 1 || req.getMaxLlmFailures() > 10) {
                throw BizException.badRequest("连续失败次数只能在 1 ~ 10 次之间");
            }
            wf.setMaxLlmFailures(req.getMaxLlmFailures());
        }
        if (req.getStatus() != null) {
            wf.setStatus(req.getStatus());
        }
        wf.setUpdatedAt(LocalDateTime.now());
        workflowMapper.updateById(wf);
        return toVO(wf, intent);
    }

    /** 恢复默认：删掉现有步骤和提示词，按模板重建 */
    @Transactional
    public AgentVO reset(Integer intentId) {
        Intent intent = requireLevel2(intentId);
        AgentWorkflow wf = workflowMapper.selectOne(new LambdaQueryWrapper<AgentWorkflow>()
                .eq(AgentWorkflow::getIntentId, intentId));
        if (wf != null) {
            List<AgentStep> steps = stepMapper.selectList(new LambdaQueryWrapper<AgentStep>()
                    .eq(AgentStep::getWorkflowId, wf.getId()));
            if (!steps.isEmpty()) {
                List<Integer> ids = steps.stream().map(AgentStep::getId).toList();
                promptMapper.delete(new LambdaQueryWrapper<AgentPrompt>().in(AgentPrompt::getStepId, ids));
                stepMapper.delete(new LambdaQueryWrapper<AgentStep>().in(AgentStep::getId, ids));
            }
            workflowMapper.deleteById(wf.getId());
        }
        wf = initWorkflow(intent);
        return toVO(wf, intent);
    }

    /** 删除意图时连带清理它的工作流 */
    @Transactional
    public void removeByIntent(Integer intentId) {
        AgentWorkflow wf = workflowMapper.selectOne(new LambdaQueryWrapper<AgentWorkflow>()
                .eq(AgentWorkflow::getIntentId, intentId));
        if (wf == null) {
            return;
        }
        List<AgentStep> steps = stepMapper.selectList(new LambdaQueryWrapper<AgentStep>()
                .eq(AgentStep::getWorkflowId, wf.getId()));
        if (!steps.isEmpty()) {
            List<Integer> ids = steps.stream().map(AgentStep::getId).toList();
            promptMapper.delete(new LambdaQueryWrapper<AgentPrompt>().in(AgentPrompt::getStepId, ids));
            stepMapper.delete(new LambdaQueryWrapper<AgentStep>().in(AgentStep::getId, ids));
        }
        workflowMapper.deleteById(wf.getId());
    }

    // ---------------------------------------------------------------- 步骤

    @Transactional
    public AgentStepVO updateStep(Integer stepId, AgentStepSaveRequest req) {
        AgentStep step = stepMapper.selectById(stepId);
        if (step == null) {
            throw BizException.notFound("步骤不存在：id=" + stepId);
        }
        if (StringUtils.hasText(req.getName())) {
            String name = req.getName().trim();
            if (name.isEmpty()) {
                throw BizException.badRequest("步骤名称不能为空");
            }
            step.setName(name);
        }
        if (StringUtils.hasText(req.getStage())) {
            step.setStage(checkIn(req.getStage(), STAGES, "所属段"));
        }
        if (StringUtils.hasText(req.getStepType())) {
            step.setStepType(checkIn(req.getStepType(), STEP_TYPES, "步骤类型"));
        }
        if (req.getStatus() != null) {
            step.setStatus(req.getStatus());
        }
        if (req.getModel() != null) {
            step.setModel(req.getModel().trim());
        }
        if (req.getTemperature() != null) {
            BigDecimal t = req.getTemperature();
            if (t.compareTo(BigDecimal.ZERO) < 0 || t.compareTo(new BigDecimal("2")) > 0) {
                throw BizException.badRequest("温度只能在 0 ~ 2 之间");
            }
            step.setTemperature(t);
        }
        if (req.getMaxTokens() != null) {
            if (req.getMaxTokens() < 1 || req.getMaxTokens() > 32000) {
                throw BizException.badRequest("最大输出长度只能在 1 ~ 32000 之间");
            }
            step.setMaxTokens(req.getMaxTokens());
        }
        if (req.getParams() != null) {
            step.setParams(req.getParams().trim());
        }
        if (StringUtils.hasText(req.getFailMode())) {
            step.setFailMode(checkIn(req.getFailMode(), FAIL_MODES, "出错处理"));
        }
        step.setUpdatedAt(LocalDateTime.now());
        stepMapper.updateById(step);
        return toStepVO(step, listPrompts(step.getId()), placeholdersOf(step.getWorkflowId()).get(step.getId()));
    }

    // ---------------------------------------------------------------- 提示词

    @Transactional
    public AgentPromptVO addPrompt(Integer stepId, AgentPromptSaveRequest req) {
        AgentStep step = stepMapper.selectById(stepId);
        if (step == null) {
            throw BizException.notFound("步骤不存在：id=" + stepId);
        }
        AgentPrompt p = new AgentPrompt();
        p.setStepId(stepId);
        p.setName(text(req.getName()));
        p.setContent(req.getContent().trim());
        p.setSort(req.getSort() != null ? req.getSort() : nextPromptSort(stepId));
        p.setStatus(req.getStatus() == null ? 1 : req.getStatus());
        LocalDateTime now = LocalDateTime.now();
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        promptMapper.insert(p);
        return toPromptVO(p);
    }

    @Transactional
    public AgentPromptVO updatePrompt(Integer promptId, AgentPromptSaveRequest req) {
        AgentPrompt p = promptMapper.selectById(promptId);
        if (p == null) {
            throw BizException.notFound("提示词不存在：id=" + promptId);
        }
        if (req.getName() != null) {
            p.setName(req.getName().trim());
        }
        p.setContent(req.getContent().trim());
        if (req.getSort() != null) {
            p.setSort(req.getSort());
        }
        if (req.getStatus() != null) {
            p.setStatus(req.getStatus());
        }
        p.setUpdatedAt(LocalDateTime.now());
        promptMapper.updateById(p);
        return toPromptVO(p);
    }

    @Transactional
    public void removePrompt(Integer promptId) {
        AgentPrompt p = promptMapper.selectById(promptId);
        if (p == null) {
            throw BizException.notFound("提示词不存在：id=" + promptId);
        }
        promptMapper.deleteById(promptId);
    }

    // ---------------------------------------------------------------- 初始化

    private AgentWorkflow initWorkflow(Intent intent) {
        AgentWorkflow wf = new AgentWorkflow();
        wf.setIntentId(intent.getId());
        wf.setMaxRounds(DEFAULT_MAX_ROUNDS);
        wf.setExitConditions("缺口清零,只余一个候选");
        wf.setFallbackReply(DEFAULT_FALLBACK_REPLY);
        wf.setTimeoutSeconds(DEFAULT_TIMEOUT_SECONDS);
        wf.setMaxLlmFailures(DEFAULT_MAX_LLM_FAILURES);
        wf.setStatus(1);
        LocalDateTime now = LocalDateTime.now();
        wf.setCreatedAt(now);
        wf.setUpdatedAt(now);
        workflowMapper.insert(wf);

        int sort = 10;
        for (StepTpl tpl : DEFAULT_STEPS) {
            AgentStep step = new AgentStep();
            step.setWorkflowId(wf.getId());
            step.setStage(tpl.stage);
            step.setName(tpl.name);
            step.setStepType(tpl.type);
            step.setSort(sort);
            step.setStatus(1);
            step.setModel(tpl.model);
            step.setTemperature(BigDecimal.valueOf(tpl.temperature));
            step.setMaxTokens(tpl.maxTokens);
            step.setParams(tpl.params);
            step.setFailMode(tpl.failMode);
            step.setCreatedAt(now);
            step.setUpdatedAt(now);
            stepMapper.insert(step);

            int psort = 10;
            for (String[] pair : tpl.prompts) {
                AgentPrompt p = new AgentPrompt();
                p.setStepId(step.getId());
                p.setName(pair[0]);
                p.setContent(pair[1]);
                p.setSort(psort);
                p.setStatus(1);
                p.setCreatedAt(now);
                p.setUpdatedAt(now);
                promptMapper.insert(p);
                psort += 10;
            }
            sort += 10;
        }
        return wf;
    }

    // ---------------------------------------------------------------- 组装

    private AgentVO toVO(AgentWorkflow wf, Intent intent) {
        AgentVO vo = new AgentVO();
        vo.setId(wf.getId());
        vo.setIntentId(wf.getIntentId());
        vo.setIntentName(intent.getName());
        vo.setMaxRounds(wf.getMaxRounds());
        vo.setExitConditions(wf.getExitConditions());
        vo.setFallbackReply(wf.getFallbackReply());
        vo.setTimeoutSeconds(wf.getTimeoutSeconds());
        vo.setMaxLlmFailures(wf.getMaxLlmFailures());
        vo.setStatus(wf.getStatus());

        List<AgentStep> steps = stepMapper.selectList(new LambdaQueryWrapper<AgentStep>()
                .eq(AgentStep::getWorkflowId, wf.getId())
                .orderByAsc(AgentStep::getSort).orderByAsc(AgentStep::getId));
        Map<Integer, List<AgentPromptVO>> promptMap = new LinkedHashMap<>();
        if (!steps.isEmpty()) {
            List<Integer> ids = steps.stream().map(AgentStep::getId).toList();
            for (AgentPrompt p : promptMapper.selectList(new LambdaQueryWrapper<AgentPrompt>()
                    .in(AgentPrompt::getStepId, ids)
                    .orderByAsc(AgentPrompt::getSort).orderByAsc(AgentPrompt::getId))) {
                promptMap.computeIfAbsent(p.getStepId(), k -> new ArrayList<>()).add(toPromptVO(p));
            }
        }
        Map<Integer, List<String>> placeMap = placeholdersOf(wf.getId());
        List<AgentStepVO> out = new ArrayList<>(steps.size());
        for (AgentStep s : steps) {
            AgentStepVO svo = toStepVO(s, promptMap.getOrDefault(s.getId(), List.of()), placeMap.get(s.getId()));
            out.add(svo);
        }
        vo.setSteps(out);
        return vo;
    }

    private AgentStepVO toStepVO(AgentStep s, List<AgentPromptVO> prompts, List<String> placeholders) {
        AgentStepVO vo = new AgentStepVO();
        vo.setId(s.getId());
        vo.setWorkflowId(s.getWorkflowId());
        vo.setStage(s.getStage());
        vo.setName(s.getName());
        vo.setStepType(s.getStepType());
        vo.setSort(s.getSort());
        vo.setStatus(s.getStatus());
        vo.setModel(s.getModel());
        vo.setTemperature(s.getTemperature());
        vo.setMaxTokens(s.getMaxTokens());
        vo.setParams(s.getParams());
        vo.setFailMode(s.getFailMode());
        vo.setPrompts(prompts == null ? List.of() : prompts);
        vo.setPlaceholders(placeholders == null ? List.of() : placeholders);
        return vo;
    }

    private AgentPromptVO toPromptVO(AgentPrompt p) {
        AgentPromptVO vo = new AgentPromptVO();
        vo.setId(p.getId());
        vo.setStepId(p.getStepId());
        vo.setName(p.getName());
        vo.setContent(p.getContent());
        vo.setSort(p.getSort());
        vo.setStatus(p.getStatus());
        return vo;
    }

    /**
     * 每一步能用哪些占位符：只包含它之前步骤已经产出的，写后面的值没有意义。
     * 返回 步骤ID -> 可用占位符。
     */
    private Map<Integer, List<String>> placeholdersOf(Integer workflowId) {
        List<AgentStep> steps = stepMapper.selectList(new LambdaQueryWrapper<AgentStep>()
                .eq(AgentStep::getWorkflowId, workflowId)
                .orderByAsc(AgentStep::getSort).orderByAsc(AgentStep::getId));
        Map<Integer, List<String>> out = new LinkedHashMap<>();
        List<String> available = new ArrayList<>(List.of("{{患者原话}}", "{{意图名称}}"));
        available.addAll(LOOP_STATE);
        for (AgentStep s : steps) {
            out.put(s.getId(), new ArrayList<>(available));
            List<String> produced = PRODUCE.get(s.getName());
            if (produced != null) {
                for (String p : produced) {
                    if (!available.contains(p)) {
                        available.add(p);
                    }
                }
            }
        }
        return out;
    }

    private List<AgentPromptVO> listPrompts(Integer stepId) {
        List<AgentPromptVO> out = new ArrayList<>();
        for (AgentPrompt p : promptMapper.selectList(new LambdaQueryWrapper<AgentPrompt>()
                .eq(AgentPrompt::getStepId, stepId)
                .orderByAsc(AgentPrompt::getSort).orderByAsc(AgentPrompt::getId))) {
            out.add(toPromptVO(p));
        }
        return out;
    }

    private int nextPromptSort(Integer stepId) {
        AgentPrompt last = promptMapper.selectOne(new LambdaQueryWrapper<AgentPrompt>()
                .eq(AgentPrompt::getStepId, stepId)
                .orderByDesc(AgentPrompt::getSort).last("limit 1"));
        return last == null ? 10 : last.getSort() + 10;
    }

    // ---------------------------------------------------------------- 校验

    private Intent requireLevel2(Integer intentId) {
        Intent intent = intentId == null ? null : intentMapper.selectById(intentId);
        if (intent == null) {
            throw BizException.notFound("意图不存在：id=" + intentId);
        }
        if (intent.getLevel() == null || intent.getLevel() != 2) {
            throw BizException.badRequest("只有二级意图可以配工作流，一级意图请先建二级");
        }
        return intent;
    }

    private String checkIn(String raw, List<String> allowed, String label) {
        String v = raw.trim();
        if (!allowed.contains(v)) {
            throw BizException.badRequest(label + "只能是：" + String.join(" / ", allowed));
        }
        return v;
    }

    private String checkExit(String raw) {
        List<String> picked = new ArrayList<>();
        for (String part : raw.split("[,，]")) {
            String v = part.trim();
            if (v.isEmpty()) {
                continue;
            }
            if (!EXIT_OPTIONS.contains(v)) {
                throw BizException.badRequest("任务完成口径只能是：" + String.join(" / ", EXIT_OPTIONS));
            }
            if (!picked.contains(v)) {
                picked.add(v);
            }
        }
        if (picked.isEmpty()) {
            throw BizException.badRequest("任务完成口径至少要留一条，否则流程永远不会正常收尾");
        }
        return String.join(",", picked);
    }

    private String text(String raw) {
        return raw == null ? "" : raw.trim();
    }

    // ---------------------------------------------------------------- 试运行

    /**
     * 把提示词里的占位符换成示例数据，真发给模型跑一次。只展示，不落库、不产生问诊记录。
     */
    public AgentPreviewVO preview(Integer stepId, AgentPreviewRequest req) {
        AgentStep step = stepMapper.selectById(stepId);
        if (step == null) {
            throw BizException.notFound("步骤不存在：id=" + stepId);
        }
        AgentPrompt prompt;
        if (req != null && req.getPromptId() != null) {
            prompt = promptMapper.selectById(req.getPromptId());
            if (prompt == null || !stepId.equals(prompt.getStepId())) {
                throw BizException.badRequest("提示词不存在或不属于这个步骤");
            }
        } else {
            prompt = promptMapper.selectOne(new LambdaQueryWrapper<AgentPrompt>()
                    .eq(AgentPrompt::getStepId, stepId)
                    .eq(AgentPrompt::getStatus, 1)
                    .orderByAsc(AgentPrompt::getSort).last("limit 1"));
            if (prompt == null) {
                throw BizException.badRequest("这个步骤没有启用的提示词，先加一条");
            }
        }

        Map<String, String> filled = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        String input = req == null ? null : req.getInput();
        String rendered = render(prompt.getContent(), StringUtils.hasText(input) ? input.trim() : null, filled, warnings);

        AgentPreviewVO vo = new AgentPreviewVO();
        vo.setStepName(step.getName());
        vo.setModel(StringUtils.hasText(step.getModel()) ? step.getModel() : llmClient.defaultModel());
        vo.setRendered(rendered);
        vo.setFilled(filled);
        vo.setWarnings(warnings);

        long t0 = System.currentTimeMillis();
        String output = llmClient.chat(rendered, step.getModel(), step.getTemperature(), step.getMaxTokens());
        vo.setMs(System.currentTimeMillis() - t0);
        vo.setOutput(output);
        return vo;
    }

    private String render(String content, String patientInput, Map<String, String> filled, List<String> warnings) {
        if (content == null) {
            return "";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{\\{[^}]+}}").matcher(content);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String key = m.group();
            String value;
            if ("{{患者原话}}".equals(key) && StringUtils.hasText(patientInput)) {
                value = patientInput;
            } else {
                value = SAMPLES.get(key);
            }
            if (value == null) {
                warnings.add(key + " 没有示例值，原样保留");
                value = key;
            }
            filled.put(key, value);
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    // ---------------------------------------------------------------- 默认模板

    private static final class StepTpl {
        final String stage;
        final String name;
        final String type;
        final String model;
        final double temperature;
        final int maxTokens;
        final String params;
        final String failMode;
        final String[][] prompts;

        StepTpl(String stage, String name, String type, String model, double temperature, int maxTokens,
                String params, String failMode, String[][] prompts) {
            this.stage = stage;
            this.name = name;
            this.type = type;
            this.model = model;
            this.temperature = temperature;
            this.maxTokens = maxTokens;
            this.params = params;
            this.failMode = failMode;
            this.prompts = prompts;
        }
    }

    /** 每一步新产出的占位符，按顺序累积给后面用 */
    private static final Map<String, List<String>> PRODUCE = new LinkedHashMap<>();

    static {
        PRODUCE.put("语义切片", List.of("{{语义单元}}"));
        PRODUCE.put("症状落地", List.of("{{已采症状}}", "{{否定症状}}", "{{症状选项}}", "{{指征清单}}"));
        PRODUCE.put("安全筛查", List.of("{{红旗清单}}"));
        PRODUCE.put("追问选项抽取", List.of("{{已选指征}}"));
        PRODUCE.put("证候匹配", List.of("{{候选证候}}", "{{治法建议}}"));
        PRODUCE.put("疾病导诊", List.of("{{候选疾病}}"));
        PRODUCE.put("缺口计算", List.of("{{缺口清单}}"));
        PRODUCE.put("生成追问", List.of("{{本轮追问}}"));
        PRODUCE.put("判定收敛", List.of("{{结论档位}}", "{{排除项}}"));
        PRODUCE.put("结论组织", List.of("{{结论文字}}"));
        PRODUCE.put("报告输出", List.of("{{报告}}"));
    }

    private static final List<StepTpl> DEFAULT_STEPS = List.of(
            new StepTpl("入口", "意图识别", "模型", "", 0.0, 200, "", "中断", new String[][]{
                    {"提示词", """
                            # 角色
                            你是一位中医互联网医院的预检分诊员，负责判断患者这句话该走哪个问诊流程。

                            # 指令
                            判断患者原话是否属于「{{意图名称}}」问诊。

                            患者原话：{{患者原话}}

                            # 约束
                            - 你的输出是给系统分流的内部信号，患者看不到，绝不许写成对话、问候或解释
                            - 只判断是否属于「{{意图名称}}」，不判断证型，不给任何医学建议
                            - 患者只是打招呼、问价格、问流程，或说的是与身体不适无关的事，判「未命中」
                            - 患者描述了「{{意图名称}}」相关的不适，判「命中」
                            - 不得编造原话里没有的症状

                            # 示例
                            输入："我最近总是失眠，晚上翻来覆去睡不着，白天浑身没劲"
                            输出：命中
                            输入："你们几点上班，能刷医保吗"
                            输出：未命中

                            # 输出格式
                            只输出下面两个词之一，不加标点、不加解释、不写任何其他文字：
                            命中
                            未命中
                            预期输出：
                            命中
                            """}
            }),
            new StepTpl("循环", "语义切片", "本地", "", 0.0, 500, "", "中断", new String[][]{}),
            new StepTpl("循环", "症状落地", "本地", "", 0.0, 800, "", "降级", new String[][]{}),
            // 主体是规则（查表拼选项、不调模型），这条提示词只在患者点「还有情况要补充」时被调用：
            // 把那句自由文本归一成红旗编号。判定仍查表，模型自造的编号直接丢。
            new StepTpl("循环", "安全筛查", "规则", "", 0.0, 300, "", "降级", new String[][]{
                    {"补充说明归一", """
                            # 角色
                            你是中医问诊系统的安全筛查归一器。患者在做辨证问答的间隙，补充了一句自述，
                            你要判断这句话里有没有提到下面清单中的危险情况。

                            # 指令
                            把患者原话逐条比对「危险情况清单」：
                            1. 患者明确描述了清单里某一条的现象 → 给它编号
                            2. 患者只是在描述普通症状（疼、酸、累、睡不着、没胃口）→ 不算命中
                            3. 患者说的是「没有」「不是」「以前有过现在没有」→ 不算命中

                            # 约束
                            - 编号必须逐字来自清单，不许自造，也不许把两条合成一条。
                            - 患者没提到的不要猜，不要靠单个字硬套（看到「疼」就套「突然痛起来」）。
                            - 拿不准时倾向给编号：多报一条最多让他多问一句，漏一条可能耽误。
                            - 只判「有没有说过这个现象」，不判危险程度——那是系统的活。
                            - 一条都对不上就填 none。

                            # 危险情况清单
                            {{红旗清单}}

                            # 患者补充
                            {{患者补充}}

                            # 示例
                            清单：
                            R001 突然一下就痛起来，几秒到一分钟就到最痛
                            R002 发烧，脖子发硬、低头费劲
                            R003 越来越重，咳嗽、用力、弯腰时更痛

                            输入：疼起来是慢慢加重的，不像被砸一下那么突然，也没发烧
                            输出：none

                            输入：昨天开始发烧，脖子也硬，低头很费劲
                            输出：R002

                            输入：这两天越来越严重，一咳嗽就更疼
                            输出：R003

                            # 输出格式
                            只输出编号，多条用逗号分隔，一条都没有输出 none。
                            不要输出解释，不要输出原文，不要输出 JSON。

                            输出："""}
            }),
            new StepTpl("循环", "追问选项抽取", "模型", "", 0.0, 500, "", "降级", new String[][]{
                    {"提示词", """
                            # 角色
                            你是一位中医问诊的语义归一助手，负责把患者的口语对应到指征表里已有的编号。

                            # 指令
                            把患者这句话里提到的身体表现，逐条对应到下面列出的指征编号上。

                            患者原话：{{语义单元}}
                            已识别症状：{{已采症状}}

                            可用指征（编号 指征）：
                            {{指征清单}}

                            # 约束
                            - 只能从上面出现过的编号里选，编号必须原样抄回，不许自造、不许改数字
                            - 患者没提到的不要输出，宁可少输出也不许猜
                            - 患者明确否认的（「不闷」「没有心慌」）不要选
                            - 只说症状名而没说具体表现时（「我头痛」），输出「无」——症状由系统另外采集
                            - 一条都对不上时，输出「无」

                            # 示例
                            输入："后脑勺连着脖子那块发紧，像被带子勒住"
                            输出：ZD-0001 头痛连及项背
                            ZD-0002 拘急收紧感
                            输入："就是有点痛，说不上来什么感觉"
                            输出：无

                            # 输出格式
                            每行一条，按「编号 指征」原样抄回，不要加解释、不要写别的字：
                            ZD-0001 头痛连及项背
                            一条都对不上时，只输出：
                            无
                            预期输出：
                            ZD-0001 头痛连及项背
                            """}
            }),
            new StepTpl("循环", "证候匹配", "查表", "", 0.0, 0, "", "中断", new String[][]{}),
            new StepTpl("循环", "疾病导诊", "查表", "", 0.0, 0, "", "中断", new String[][]{}),
            new StepTpl("循环", "缺口计算", "规则", "", 0.0, 0,
                    "{\"分差阈值\":15,\"并列上限\":2,\"必填缺失需追问\":true}", "中断", new String[][]{}),
            new StepTpl("循环", "生成追问", "模型", "", 0.0, 400, "", "降级", new String[][]{
                    {"提示词", """
                            # 角色
                            你是一位中医问诊的分诊台，只负责把系统选好的这一问，用患者听得懂的话问出来。

                            # 指令
                            把下面这句现成的问话改写一遍，意思和范围都不许变。

                            这一问：{{待问问题}}
                            已知症状：{{已采症状}}
                            还缺的方面：{{缺口清单}}
                            问过的问题：{{已问问题}}

                            # 约束
                            - 只输出一句问话，不超过 30 字，末尾一个问号
                            - 不许扩大或缩小范围：问的是「什么时候开始」，就不要改写成「痛了多久、吃过什么药」
                            - 不许换角度：不许把「哪一种感觉」改写成「哪个位置」
                            - 不许在句子里列举具体症状名，选项由按钮呈现
                            - 只能用已知症状做衔接（例如「除了头痛」），不许提还没确认的症状
                            - 不出现术语，不给建议，不下结论，不说「您可能是」

                            # 示例
                            输入：这一问「这次头痛是从什么时候开始的？」
                            输出：这次头痛是从什么时候开始的？
                            输入：这一问「头痛起来是哪一种感觉？」
                            输出：头痛起来是哪种感觉？
                            输入：这一问「有没有发烧？口渴想喝水吗？」
                            输出：有没有发烧，或者特别想喝水？

                            # 输出格式
                            只输出这一句问话，不要编号、不要解释、不要引号。
                            预期输出：
                            这次头痛是从什么时候开始的？
                            """}
            }),
            new StepTpl("收尾", "判定收敛", "规则", "", 0.0, 0,
                    "{\"否定即排除\":true,\"必需项未齐不下定论\":true}", "中断", new String[][]{}),
            new StepTpl("收尾", "结论组织", "模型", "", 0.0, 600, "", "降级", new String[][]{
                    {"提示词", """
                            # 角色
                            你是一位中医内科医师，负责把系统已经算好的辨证结果讲成患者听得懂的一段话。

                            # 指令
                            根据下面的结构化判定，说清判断依据和结论。

                            患者说过的：{{已采症状}}
                            患者否认的：{{否定症状}}
                            证候判定：{{候选证候}}
                            档位：{{结论档位}}
                            被排除的：{{排除项}}
                            就医提示：{{就医提示}}
                            治法：{{治法建议}}

                            # 约束
                            - 只用给定的判定结果，不得自行改判、不得新增或替换证候
                            - 必须提到患者说过的至少一条表现，让他知道自己说的话被记住了
                            - 档位不是「确定」时，必须说明还需要进一步确认，不许说成确诊
                            - 证候判定为空时，直说现有证型对不上这组表现，并建议挂号面诊；不许编证型、不许编治法
                            - 不得编造患者没说过的症状
                            - 被排除的证候只能说「这条先不考虑」，不许解释成病情加重
                            - 就医提示不是「无」时，必须原样带上这句，并放在证型名之后、用药建议之前
                            - 不许出现「档位」「主症」「次症」「主要指征」「次要指征」「候选证候」这些内部用词，患者听不懂也不需要知道
                            - 一段话说完就停，不列点、不加标题、不加免责声明

                            # 示例
                            输入：患者说过的「头痛、头晕」，证候判定「Z042 肝阳上亢证 主症 2/2」，档位「确定」，治法「平肝潜阳」
                            输出：您提到的头痛和头晕，两条主要表现都对得上，比较符合肝阳上亢。治法是平肝潜阳，具体用药请由医生面诊后开具。
                            输入：患者说过的「头晕」，患者否认的「头痛」，证候判定「无」，档位「信息不足」，被排除「Z042 肝阳上亢证（患者否认头痛）」
                            输出：您说的头晕我记下了，但您否认头痛，肝阳上亢这条先不考虑。这组表现和现有证型都对不上，这次判断不了，建议挂号面诊，把情况当面讲给医生。

                            # 输出格式
                            输出一段连续的中文，60 到 150 字，不换行、不列点、不带任何前缀。
                            预期输出：
                            您提到的头痛和头晕，两条主要表现都对得上，比较符合肝阳上亢。治法是平肝潜阳，具体用药请由医生面诊后开具。
                            """}
            }),
            new StepTpl("收尾", "报告输出", "输出", "", 0.0, 0, "", "中断", new String[][]{})
    );
}
