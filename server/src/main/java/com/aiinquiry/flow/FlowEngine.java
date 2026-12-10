package com.aiinquiry.flow;

import com.aiinquiry.agent.llm.LlmClient;
import com.aiinquiry.common.BizException;
import com.aiinquiry.intent.entity.Intent;
import com.aiinquiry.intent.mapper.IntentMapper;
import com.aiinquiry.symptom.entity.Symptom;
import com.aiinquiry.symptom.mapper.SymptomMapper;
import com.aiinquiry.rag.service.RagRerankService;
import com.aiinquiry.system.service.SysConfigService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 新问诊流程的引擎。一条链走完：判意图 → 认症状 → 定病 → 定证型 → 出结论。
 *
 * <p>分工的死线：
 * <ul>
 *   <li>模型只做三件事：判意图、认症状、出一句能分开候选的问话。</li>
 *   <li>本地只做三件事：按引用校验、按集合排除、按模板拼结论。</li>
 *   <li>模型从来不说「我判断是风寒」—— 证型名只出现在选项的 target 标签上，
 *       最后是谁，由「池子里还剩几个」决定。</li>
 * </ul>
 *
 * <p>两条校验挡在每一次出题之后：quote 必须在材料里原样存在（防编），
 * 且只在一个候选里出现（防共有项白问）。过不了就作废这一问，绝不采信。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FlowEngine {

    private final LlmClient llm;
    private final KbMaterialService kb;
    private final IntentMapper intentMapper;
    private final SymptomMapper symptomMapper;
    private final RagRerankService rerank;
    private final SysConfigService config;
    private final BodyPartService bodyPart;
    private final com.aiinquiry.kb.mapper.BodyPartBaseMapper bodyPartBase;

    private final ObjectMapper json = new ObjectMapper();

    /** 提问轮次上限。到顶就止损，不硬判 */
    private static final int MAX_ROUNDS = 6;

    /** 一条问题连续「说不好」超过这个次数就放弃这条线 */
    private static final int MAX_UNKNOWN = 2;

    /**
     * 一屏最多摆这么多条选项（不含「都不像 / 说不好」）。
     *
     * <p>不是拍脑袋定的：手机一屏能看见四五条，十二条要滑两下。
     * 超过这个数，患者就不再逐条读了，多选「没勾 = 没有」的前提也就不成立。
     */
    private static final int MAX_OPTIONS_ON_SCREEN = 12;

    /** 认症状是否先走「召回 + 重排 + 在原文里指认」。0 = 走症状词表（老路），1 = 新路 */
    private static final String CFG_RAG_SYMPTOM = "rag_symptom_enabled";

    /** 送去指认的段落数。4 段已经能覆盖主讲 + 相邻鉴别，再多提示词就开始变长而没用 */
    private static final int RAG_TOP_K = 4;

    /** 召回池大小：要够大才兜得住同义词，但粗排之后只留 4 段 */
    private static final int RAG_COARSE = 16;

    /** 溯源里每段召回原文存多少字：够认出是哪一段就行，整段存会把记录撑到几百 KB */
    private static final int SEG_TEXT_MAX = 240;

    public static final String STAGE_INTENT = "INTENT";
    public static final String STAGE_SYMPTOM = "SYMPTOM";
    public static final String STAGE_CHIEF = "CHIEF";
    public static final String STAGE_DISEASE = "DISEASE";
    public static final String STAGE_SYNDROME = "SYNDROME";
    public static final String STAGE_RESULT = "RESULT";
    public static final String STAGE_ANSWER = "ANSWER";
    public static final String STAGE_FALLBACK = "FALLBACK";

    // ================================================================ 入口

    /** 患者说了第一句话 */
    public void start(FlowSession s, String text) {
        s.getTurns().add(new FlowSession.Turn("patient", text));
        s.setStage(STAGE_INTENT);
        s.getHistory().add(Map.of("role", "user", "content", text));

        String code = judgeIntent(s, text);
        String kind = intentKind(s.getIntentName(), code);
        s.setIntentCode(code);
        s.getHistory().add(Map.of("role", "assistant", "content", "意图=" + code + "/" + kind));
        trace(s, "判意图：" + s.getIntentName() + "（" + code + "）", "判意图");

        if (!"CONSULT".equals(kind)) {
            answerNonConsult(s, kind, text);
            return;
        }

        pickSymptoms(s, text);
    }

    /** 患者答了当前这一屏 */
    public void answer(FlowSession s, String pickKey, List<String> pickKeys, String freeText) {
        FlowSession.Ask ask = s.getAsk();

        // 已经收尾（兜底说完话）之后患者又开口：把这句话当成新的一句重开一轮。
        // 这里不能抛「当前没有待回答的问题」—— 那是系统话，患者会以为问诊坏了，
        // 而他只是接着说了一句。
        if (ask == null || STAGE_FALLBACK.equals(s.getStage())) {
            String again = StringUtils.hasText(freeText) ? freeText.trim() : "";
            if (!StringUtils.hasText(again)) {
                throw BizException.badRequest("当前没有待回答的问题");
            }
            s.setSymMiss(0);
            start(s, again);
            return;
        }

        // 勾选可能是一条（单选卡）也可能是几条（多选卡），统一收成一个集合。
        // 点选项就直接用；自己打字的，先归到某一条选项上，归不上才当没听懂重问。
        // 不归一的话，患者打一整句「胀得厉害还犯恶心」会被丢掉，同一句再问一遍。
        List<String> picks = new ArrayList<>();
        if (pickKeys != null) {
            for (String k : pickKeys) {
                if (StringUtils.hasText(k)) {
                    picks.add(k.trim());
                }
            }
        }
        if (picks.isEmpty() && StringUtils.hasText(pickKey)) {
            picks.add(pickKey.trim());
        }
        // 没有选项的屏（只有一句「您哪方面不舒服」）不用做归一 —— 他没有可归的东西，
        // 调一次模型反而多花一秒、还可能归到一个不存在的 key 上。
        if (picks.isEmpty() && StringUtils.hasText(freeText) && !ask.getOptions().isEmpty()) {
            picks.addAll(resolvePick(s, ask, freeText.trim()));
        }
        String said = StringUtils.hasText(freeText) ? freeText.trim() : optionTexts(ask, picks);
        s.getTurns().add(new FlowSession.Turn("patient", said));
        s.getHistory().add(Map.of("role", "user", "content", said));

        // 认症状这一屏：它没有选项，患者说的就是「哪儿不舒服」，重走一遍归一。
        // 原来 switch 里没有这一支，患者一开口就撞「当前阶段不接受回答：SYMPTOM」，
        // 而且问诊从此卡死 —— 说什么都只回这一句。
        if (STAGE_SYMPTOM.equals(s.getStage())) {
            pickSymptoms(s, said);
            return;
        }

        switch (s.getStage()) {
            case STAGE_CHIEF -> onChief(s, picks.isEmpty() ? null : picks.get(0));
            case STAGE_DISEASE -> onDisease(s, ask, picks);
            case STAGE_SYNDROME -> onSyndrome(s, ask, picks);
            default -> throw BizException.badRequest("当前阶段不接受回答：" + s.getStage());
        }
    }

    /**
     * 把一句话归到当前某一屏的选项上。
     *
     * <p>先本地做包含匹配（患者常直接复述选项里的说法），匹配不到再问一次模型。
     * 两条都落空就返回空集合 —— 上层按「没听懂」处理，重问这一句，
     * 不假装听懂，更不猜一个最像的塞进证据里。
     *
     * <p>多选屏允许一句话对上好几条（「我鼻塞还怕冷」），所以返回的是集合。
     */
    private List<String> resolvePick(FlowSession s, FlowSession.Ask ask, String text) {
        String t = normalize(text);
        if (ask.isMulti()) {
            // 多选：只说「有」，所以凡是他的原话里出现的选项都算勾上。
            // 这里不用「选项里含患者的话」这种反向匹配 —— 患者说两个字就命中一片，
            // 等于替他勾了一堆没说的东西。
            List<String> hits = new ArrayList<>();
            for (FlowSession.Option o : ask.getOptions()) {
                if (o.isNone() || o.isUnknown()) {
                    continue;
                }
                String label = normalize(o.getText());
                if (label.length() >= 2 && t.contains(label)) {
                    hits.add(o.getKey());
                }
            }
            if (!hits.isEmpty()) {
                return hits;
            }
        } else {
            String bestKey = null;
            int bestLen = 0;
            for (FlowSession.Option o : ask.getOptions()) {
                if (o.isNone() || o.isUnknown()) {
                    continue;
                }
                String label = normalize(o.getText());
                boolean hit = t.contains(label) || (t.length() >= 2 && label.contains(t));
                if (hit && label.length() > bestLen) {
                    bestKey = o.getKey();
                    bestLen = label.length();
                }
            }
            if (bestKey != null) {
                return List.of(bestKey);
            }
        }
        try {
            StringBuilder sb = new StringBuilder();
            for (FlowSession.Option o : ask.getOptions()) {
                sb.append(o.getKey()).append(' ').append(o.getText()).append('\n');
            }
            String raw = askModel(s, "追问归一（把患者的自由作答归到这一屏的选项上）",
                    FlowPrompt.pick(ask.getQuestion(), sb.toString(), text, ask.isMulti()),
                    BigDecimal.ZERO, 200);
            JsonNode node = parse(raw);
            if (node == null) {
                markLast(s, "返回解析不出 JSON，这一句当没听懂，重问这一屏");
                return List.of();
            }
            List<String> out = new ArrayList<>();
            if (ask.isMulti()) {
                for (JsonNode n : node.path("picks")) {
                    String key = n.asText("").trim();
                    if (findOption(ask, key) != null && !out.contains(key)) {
                        out.add(key);
                    }
                }
            } else {
                String key = node.path("pick").asText("").trim();
                if (findOption(ask, key) != null) {
                    out.add(key);
                }
            }
            markLast(s, out.isEmpty()
                    ? "模型给的编号不在这一屏的选项里，全部丢弃"
                    : "归一结果：" + String.join("、", out));
            return out;
        } catch (Exception e) {
            log.warn("自由作答归一失败：{}", e.getMessage());
            return List.of();
        }
    }

    // ================================================================ 模型往来

    /**
     * 调一次模型，并把这来一回原样记进会话（只给后台调试页看）。
     *
     * <p>包一层而不是每处各记一遍：五处调用各自有 try/catch，
     * 散着记必然漏一处，以后新增调用点也会忘。记在统一入口上，谁都跑不掉。
     *
     * <p>失败也留一条 —— 调试页只看到「模型没用上」时，
     * 分不清是超时、报错，还是返回了但解析不出来，这三种的修法完全不同。
     */
    private String askModel(FlowSession s, String purpose, String prompt,
                            BigDecimal temperature, int maxTokens) {
        long t0 = System.currentTimeMillis();
        try {
            LlmClient.Reply reply = llm.chatWithUsage(prompt, null, temperature, maxTokens);
            recordCall(s, purpose, prompt, reply.text(), System.currentTimeMillis() - t0, "", reply);
            return reply.text();
        } catch (RuntimeException e) {
            recordCall(s, purpose, prompt, "", System.currentTimeMillis() - t0,
                    "调用失败：" + e.getMessage());
            throw e;
        }
    }

    private void recordCall(FlowSession s, String purpose, String prompt,
                            String raw, long ms, String note) {
        recordCall(s, purpose, prompt, raw, ms, note, null);
    }

    /**
     * @param reply 带用量时传模型这一次的返回值；失败或本地拼的调用传 null，
     *              用量留 -1（界面显示「未返回」），不填 0 —— 0 会被当成「没花钱」混进汇总
     */
    private void recordCall(FlowSession s, String purpose, String prompt,
                            String raw, long ms, String note, LlmClient.Reply reply) {
        FlowSession.LlmCall c = new FlowSession.LlmCall();
        c.setNo(s.getLlmCalls().size() + 1);
        c.setPurpose(purpose);
        c.setPrompt(prompt);
        c.setResponse(raw);
        c.setMs(ms);
        c.setNote(note);
        LlmClient.Usage u = reply == null ? null : reply.usage();
        c.setModel(reply == null ? null : reply.model());
        c.setPromptTokens(u == null ? -1 : u.promptTokens());
        c.setCompletionTokens(u == null ? -1 : u.completionTokens());
        c.setTotalTokens(u == null ? -1 : u.totalTokens());
        s.getLlmCalls().add(c);
    }

    /**
     * 用量单独给的那种调用（重排那一步在 rag 包里，拿回来的是两个 int，不是一个 Reply）。
     * 合计按「两个都拿到了才加」算：任一端是 -1 就说明服务商没报全，这时候凑一个和出来只会误导。
     */
    private void recordCall(FlowSession s, String purpose, String prompt,
                            String raw, long ms, String note, int promptTokens, int completionTokens) {
        recordCall(s, purpose, prompt, raw, ms, note, null);
        FlowSession.LlmCall c = s.getLlmCalls().get(s.getLlmCalls().size() - 1);
        c.setPromptTokens(promptTokens);
        c.setCompletionTokens(completionTokens);
        c.setTotalTokens(promptTokens < 0 || completionTokens < 0 ? -1 : promptTokens + completionTokens);
    }

    /** 给最近一次模型往返补一句本地校验结论，显示在返回原文下面 */
    private void markLast(FlowSession s, String note) {
        List<FlowSession.LlmCall> calls = s.getLlmCalls();
        if (!calls.isEmpty()) {
            calls.get(calls.size() - 1).setNote(note);
        }
    }

    /**
     * 写一行溯源，并把最近一次还没挂上去的模型往返挂在它下面。
     *
     * <p>为什么不在 askModel 里自己算下标：调用和写这行之间还隔着解析、选项校验、
     * 笼统重试，中间可能又插进一行（「问法太笼统，重出」），算出来的下标有一半是错的。
     * 谁写行谁挂，才不会错位 —— 后台点开某一行，看到的必须是这一步真发出去的那段。
     *
     * <p>只挂「最后一条、还没被挂过、且用途对得上」的那次：往前找会把很早以前那次
     * （比如自由作答归一）错挂到这一行上，那比不挂更糟；用途对不上则说明这一行走的是
     * 本地规则（本地认得出意图就不花一次模型调用），本来就没有往返可挂。
     */
    private void trace(FlowSession s, String line, String purposeKey) {
        s.getTrace().add(line);
        attachLastCall(s, purposeKey);
    }

    /** 把最近一次还没挂上去、且用途对得上的模型往返挂到刚写的那一行下面 */
    private void attachLastCall(FlowSession s, String purposeKey) {
        List<FlowSession.LlmCall> calls = s.getLlmCalls();
        if (calls.isEmpty()) {
            return;
        }
        FlowSession.LlmCall last = calls.get(calls.size() - 1);
        if (last.getTraceIndex() == null
                && last.getPurpose() != null && last.getPurpose().contains(purposeKey)) {
            last.setTraceIndex(s.getTrace().size() - 1);
        }
    }

    // ================================================================ 一、意图

    /**
     * 判意图，并把命中那条的意图名记进会话。
     *
     * <p>返回的是编码；编码可能来自表里的 code，也可能是我兜底生成的 I{id}。
     * 所以下游不能只认 code，要配合意图名判断类型（见 {@link #intentKind}）。
     */
    private String judgeIntent(FlowSession s, String text) {
        List<Map<String, String>> intents = enabledIntents();
        // 「感冒了，要注意什么」这类问法答案唯一：他要的就是调护，不是让你辨证。
        // 先在本地认下来 —— 既不花一次模型调用，也不会因为句子里有病名就判成问诊。
        String byRule = careAskIntent(text, intents);
        if (byRule != null) {
            s.setIntentName(intentName(intents, byRule));
            return byRule;
        }
        String prompt = FlowPrompt.intent(text, intents);
        String raw = askModel(s, "判意图（从意图表里挑一个编号）", prompt, BigDecimal.ZERO, 200);
        JsonNode node = parse(raw);
        String code = node == null ? "" : node.path("intent").asText("");
        for (Map<String, String> it : intents) {
            if (it.get("code").equalsIgnoreCase(code)) {
                s.setIntentName(it.get("name"));
                markLast(s, "编号在意图表里，判为 " + it.get("code") + " " + it.get("name"));
                return it.get("code");
            }
        }
        // 判不出来一律按问诊走：患者说身体不舒服，永远不该被挡在门外
        Map<String, String> first = intents.get(0);
        s.setIntentName(first.get("name"));
        markLast(s, node == null
                ? "返回解析不出 JSON，按第一项「" + first.get("name") + "」兜底"
                : "模型给的「" + code + "」不在意图表里，按第一项「" + first.get("name") + "」兜底");
        return first.get("code");
    }

    /** 问「要注意什么 / 怎么调理 / 忌不忌口」的，直接在本地判成调护意图 */
    private String careAskIntent(String text, List<Map<String, String>> intents) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        boolean ask = text.matches(".*(注意什么|注意些什么|要注意|怎么调理|如何调理|怎么调养|"
                + "调理|忌口|吃什么好|能不能吃|怎么预防|如何预防|平时该).*");
        if (!ask) {
            return null;
        }
        for (Map<String, String> it : intents) {
            if ("CARE".equals(intentKind(it.get("name"), it.get("code")))) {
                return it.get("code");
            }
        }
        // 意图表里没配调护这一类，就别硬判 —— 让模型按现有选项选，至少不会答错方向
        return null;
    }

    private String intentName(List<Map<String, String>> intents, String code) {
        for (Map<String, String> it : intents) {
            if (it.get("code").equalsIgnoreCase(code)) {
                return it.get("name");
            }
        }
        return code;
    }

    /**
     * 意图归类。表里 code 可能没填（后台只写了名字），所以不能只认 code。
     *
     * <p>先看 code 是否是约定的三个值，再看名字里有没有关键词 —— 两者都没有就当问诊，
     * 宁可多问一句，也不要把一个说身体不舒服的患者推到「查不到」。
     */
    private String intentKind(String name, String code) {
        String c = code == null ? "" : code.trim().toUpperCase();
        if ("CONSULT".equals(c) || "CARE".equals(c) || "LITERATURE".equals(c)) {
            return c;
        }
        String n = name == null ? "" : name;
        if (n.contains("调护") || n.contains("调理") || n.contains("预防") || n.contains("养护")
                || n.contains("注意")) {
            return "CARE";
        }
        if (n.contains("出处") || n.contains("文献") || n.contains("依据") || n.contains("来源")
                || n.contains("原文")) {
            return "LITERATURE";
        }
        return "CONSULT";
    }

    private List<Map<String, String>> enabledIntents() {
        LambdaQueryWrapper<Intent> q = new LambdaQueryWrapper<>();
        q.eq(Intent::getStatus, 1).orderByAsc(Intent::getSort).orderByAsc(Intent::getId);
        List<Intent> rows = intentMapper.selectList(q);
        List<Map<String, String>> out = new ArrayList<>();
        for (Intent row : rows) {
            // 只有二级意图参与判定：一级是分组，选它等于没选
            if (row.getLevel() != null && row.getLevel() == 1) {
                continue;
            }
            Map<String, String> m = new LinkedHashMap<>();
            m.put("code", StringUtils.hasText(row.getCode()) ? row.getCode() : "I" + row.getId());
            m.put("name", row.getName() == null ? "" : row.getName());
            m.put("remark", row.getRemark() == null ? "" : row.getRemark());
            out.add(m);
        }
        if (out.isEmpty()) {
            return List.of(Map.of("code", "CONSULT", "name", "问诊", "remark", "描述不适，需要判断情况"));
        }
        return out;
    }

    /**
     * 非问诊意图：能直答的直答，不能直答的如实说查不到。
     *
     * <p>调护之所以能直答，是因为教材的调护按病统一写、通篇不分证型。
     * 前提是先知道是哪个病 —— 单症状能唯一落到一个库时才给，落不到就转问诊。
     */
    private void answerNonConsult(FlowSession s, String intentCode, String text) {
        s.setStage(STAGE_ANSWER);
        String reply;
        if ("CARE".equalsIgnoreCase(intentCode)) {
            reply = directCare(s, text);
        } else if ("LITERATURE".equalsIgnoreCase(intentCode)) {
            reply = "这个问题我这边查不到出处。我能查的是教材里各个病的原文，"
                    + "您可以告诉我是哪个病、哪一条，我再帮您对一下。";
        } else {
            reply = "这个问题我这边查不到依据。我能做的是根据您说的不舒服，"
                    + "帮您理一理可能是什么情况、平时该注意什么。要不您先说说哪儿难受？";
        }
        s.getTurns().add(new FlowSession.Turn("doctor", reply));
        s.getTrace().add("不是问诊意图（" + intentCode + "），直接回一句，不进辨证");
    }

    private String directCare(FlowSession s, String text) {
        // 「感冒了，要注意什么」这种人已经说了病名，知识库里就有这个病 ——
        // 直接按病取调护，不必先让他把「哪儿不舒服」再说一遍。
        // 认症状这一步要关掉病名兜底，否则认不出症状时会顺手开层二，
        // 变成「问一半突然开始辨证」。
        List<Integer> byName = matchDiseaseNames(text);
        Integer baseId = byName.size() == 1 ? byName.get(0) : null;
        if (baseId != null) {
            s.getTrace().add("调护直答：这句话里认出了病名「" + kb.base(baseId).getName() + "」");
        } else {
            pickSymptoms(s, text, false);
            if (s.getPicked().isEmpty()) {
                return "您说的是哪个不舒服？比如头痛、咳嗽、睡不着，您说一个我帮您看看。";
            }
            Set<Integer> pool = intersectDiseases(s.getPicked());
            if (pool.size() != 1) {
                return "您说的这个情况可能对应几种病，我需要先问两句才能给准建议。";
            }
            baseId = pool.iterator().next();
        }
        List<String> care = kb.careItems(baseId);
        if (care.isEmpty()) {
            return "这个病的调护内容我这边还没入库，暂时给不了依据。";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("关于").append(kb.base(baseId).getName()).append("的调护，教材上写的是：\n");
        for (String c : care) {
            sb.append("· ").append(c).append('\n');
        }
        return sb.toString().trim();
    }

    /**
     * 这句话里点了知识库中的哪个病（按出现位置取最靠前的）。
     *
     * <p>和 {@link #routeByDiseaseName} 同一套判据，只是不推进流程 ——
     * 调护直答和认症状两条路都要问「他提的是哪个病」，抽出来免得判两遍判出两个结果。
     */
    private List<Integer> matchDiseaseNames(String text) {
        String t = normalize(text);
        Map<Integer, String> names = kb.names();
        Integer best = null;
        int bestPos = Integer.MAX_VALUE;
        for (Map.Entry<Integer, String> e : names.entrySet()) {
            String name = normalize(e.getValue());
            if (name.length() < 2) {
                continue;
            }
            int p = t.indexOf(name);
            if (p >= 0 && p < bestPos) {
                bestPos = p;
                best = e.getKey();
            }
        }
        return best == null ? List.of() : List.of(best);
    }

    // ================================================================ 二、症状

    private void pickSymptoms(FlowSession s, String text) {
        pickSymptoms(s, text, true);
    }

    /**
     * 认症状之一：召回 + 重排 + 在原文里指认。
     *
     * <p>和词表那条路的区别在于「凭什么」。词表那条路给模型的是「S062 腹痛（也说：肚子疼…）」，
     * 那串别称是人编的，模型挑完谁也说不清它是照哪个字定的。这条路把教材原文摆到模型眼前，
     * 每条判定必须交出「哪一段（chunkId）的哪一句（quote）」，本地再拿这句话回原文里对一遍：
     * 对不上就是编的，直接丢掉。所以溯源里看到的依据是书上的原句，不是解释。
     *
     * @return true = 认出来了，{@code s.picked} 已写好、溯源已写完、病也已经按症状落过；
     *         false = 没认出来（或链路没跑起来），调用方照旧走词表那条路
     */
    /**
     * 命中的部位关联到哪些病；空 = 不收窄。
     *
     * <p>表是离线按教材用词统计出来的（{@code body_part_base}），不是拿患者原话现搜：
     * 「脚」在 54 个内科病的正文里几乎没有，「足」又有一半是「足以」「不足」。
     */
    private List<Long> bodyPartScope(FlowSession s) {
        if (s.getBodyParts() == null || s.getBodyParts().isEmpty()) {
            return null;
        }
        java.util.LinkedHashSet<Long> ids = new java.util.LinkedHashSet<>();
        for (String p : s.getBodyParts()) {
            ids.addAll(bodyPartBase.baseIds(p));
        }
        return ids.isEmpty() ? null : new ArrayList<>(ids);
    }

    private boolean pickByRag(FlowSession s, String text, List<Map<String, String>> vocab) {
        // 命中部位就把召回范围收窄到「教材里讲过这个部位」的病。
        // 不收窄的话，「我脚不舒服」召回池里一半是只因为「不舒」两个字命中的噪声。
        List<Long> scope = bodyPartScope(s);
        if (scope != null) {
            String who = scope.stream()
                    .map(id -> kb.names().getOrDefault(id.intValue(), "库" + id))
                    .limit(8).reduce((a, b) -> a + "、" + b).orElse("");
            trace(s, "按部位收窄检索：只在讲了「" + String.join("、", s.getBodyParts())
                    + "」的 " + scope.size() + " 个病里召回（" + who
                    + (scope.size() > 8 ? "…" : "") + "）", "认症状");
        } else if (!s.getBodyParts().isEmpty()) {
            trace(s, "部位「" + String.join("、", s.getBodyParts())
                    + "」在教材里没有正文落点（54 个内科病都不讲这一块），这次不缩范围", "认症状");
        }
        RagRerankService.Result rag;
        try {
            rag = rerank.retrieve(text, RAG_TOP_K, RAG_COARSE, true, scope);
            // 收窄后一段都没召回 = 这个部位在教材里没有落点（足跟、踝、足趾都是 0 落点）。
            // 这时必须退回全库，否则「我脚后跟疼」会被自己的收窄饿死。
            if ((!rag.matched() || rag.items().isEmpty()) && scope != null) {
                trace(s, "收窄后一段都没召回（这个部位在教材里没有正文落点），退回全库再试一次", "认症状");
                rag = rerank.retrieve(text, RAG_TOP_K, RAG_COARSE, true, null);
                scope = null;
            }
        } catch (RuntimeException e) {
            traceRag(s, "召回没跑起来（" + e.getMessage() + "），这一次退回症状词表",
                    text, null, e.getMessage());
            return false;
        }
        // 重排也是一次模型调用，同样要进「模型往来」：不然溯源里会缺一段，
        // 看的人会以为筛片段是本地规则干的
        if (StringUtils.hasText(rag.llmPrompt())) {
            recordCall(s, "重排（从召回片段里挑出真在讲这句话的）",
                    rag.llmPrompt(), rag.llmRaw(), rag.llmMs(), rag.note(),
                    rag.llmPromptTokens(), rag.llmCompletionTokens());
        }
        if (!rag.matched() || rag.items().isEmpty()) {
            traceRag(s, "召回 " + rag.recalled() + " 条 → 粗排 " + toRerank(rag) + " 条送重排"
                    + " → 一段都没留：" + rag.note() + "。资料库里缺这一块", text, rag, null);
            return false;
        }

        List<Map<String, String>> chunks = new ArrayList<>();
        for (RagRerankService.Ranked r : rag.items()) {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("chunkId", String.valueOf(r.chunkId()));
            m.put("baseName", r.baseName() == null ? "" : r.baseName());
            m.put("sectionPath", r.sectionPath() == null ? (r.title() == null ? "" : r.title()) : r.sectionPath());
            m.put("text", r.fullText() == null ? r.partText() : r.fullText());
            chunks.add(m);
        }
        traceRag(s, "召回 " + rag.recalled() + " 条 → 粗排 " + toRerank(rag) + " 条送重排 → 留下 "
                + chunks.size() + " 段（"
                + chunks.stream().map(c -> c.get("baseName")).distinct()
                .reduce((a, b) -> a + "、" + b).orElse("") + "）", text, rag, null);

        String raw = askModel(s, "认症状（在召回的教材原文里指认）",
                FlowPrompt.symptomByRag(text, vocab, chunks), BigDecimal.ZERO, 700);
        JsonNode node = parse(raw);
        if (node == null) {
            markLast(s, "返回解析不出 JSON，这一次退回症状词表");
            return false;
        }

        List<Map<String, String>> picked = new ArrayList<>();
        List<String> rejects = new ArrayList<>();
        for (JsonNode n : node.path("picked")) {
            String code = n.path("code").asText("").trim();
            long cid = n.path("chunkId").asLong(-1);
            String quote = n.path("quote").asText("").trim();
            Map<String, String> v = null;
            for (Map<String, String> x : vocab) {
                if (x.get("code").equals(code)) {
                    v = x;
                    break;
                }
            }
            if (v == null) {
                rejects.add(code + "（症状表里没有这个编号）");
                continue;
            }
            RagRerankService.Ranked hit = null;
            for (RagRerankService.Ranked r : rag.items()) {
                if (r.chunkId() == cid) {
                    hit = r;
                    break;
                }
            }
            if (hit == null) {
                rejects.add(code + "（引的第 " + cid + " 段不在这次召回的结果里）");
                continue;
            }
            String src = hit.fullText() == null ? hit.partText() : hit.fullText();
            if (quote.length() < 6 || !squash(src).contains(squash(quote))) {
                rejects.add(code + "（依据在原文里找不到：「" + brief(quote) + "」）");
                continue;
            }
            if (picked.stream().anyMatch(p -> p.get("code").equals(code))) {
                continue;
            }
            Map<String, String> p = new LinkedHashMap<>(v);
            p.put("cite", quote);
            p.put("citeFrom", (hit.baseName() == null ? "" : hit.baseName()) + " / "
                    + (hit.sectionPath() == null ? (hit.title() == null ? "" : hit.title()) : hit.sectionPath()));
            picked.add(p);
        }

        s.setPicked(picked);
        if (picked.isEmpty()) {
            markLast(s, rejects.isEmpty()
                    ? "模型回了空数组：原文里没有能对上的症状"
                    : "校验全不过：" + String.join("；", rejects));
            s.getTrace().add("认症状：原文里没找到对得上的症状"
                    + (rejects.isEmpty() ? "" : "（" + rejects.size() + " 条校验不过）")
                    + "，退回症状词表");
            return false;
        }
        markLast(s, "校验通过 " + picked.size() + " 条，依据都在原文里"
                + (rejects.isEmpty() ? "" : "；丢弃：" + String.join("；", rejects)));

        trace(s, "认症状：" + picked.stream().map(p -> p.get("name"))
                .reduce((a, b) -> a + "、" + b).orElse(""), "认症状");
        for (Map<String, String> p : picked) {
            s.getTrace().add("　原文依据：「" + p.get("cite") + "」（" + p.get("citeFrom") + "）");
        }
        String why = node.path("why").asText("").trim();
        if (!why.isEmpty()) {
            s.getTrace().add("　为什么这么判：" + why);
        }
        routeBySymptoms(s);
        return true;
    }

    /**
     * 写一行召回溯源，并把这次「召回池 → 重排结果」整份挂在这一行下面。
     *
     * <p>和 {@link #trace} 一样由写行的人挂下标，不另外算 —— 中间可能已经插了别的事。
     *
     * @param rag      null 表示这次连召回都没跑起来
     * @param failNote rag 为 null 时，为什么没跑起来
     */
    private void traceRag(FlowSession s, String line, String query,
                          RagRerankService.Result rag, String failNote) {
        s.getTrace().add(line);
        // 重排也是一次模型调用，它属于这一行（不是下一行「认症状」）：
        // 不在这儿挂，前台会把它当成「没挂上步骤的往返」单独扔到页面底部，
        // 看的人就分不清这次调模型是在筛片段还是在认症状。
        attachLastCall(s, "重排");
        FlowSession.RagCall c = new FlowSession.RagCall();
        c.setNo(s.getRagCalls().size() + 1);
        c.setQuery(query);
        c.setTraceIndex(s.getTrace().size() - 1);
        if (rag == null) {
            c.setNote(failNote);
            s.getRagCalls().add(c);
            return;
        }
        c.setRecalled(rag.recalled());
        c.setBm25Used(rag.bm25Used());
        c.setMatchedTerms(new ArrayList<>(rag.matchedTerms()));
        c.setNote(rag.note());
        c.setMs(rag.elapsedMs());

        // 留下的按 chunkId 认，不按名次：同一个切片在粗排和精排里名次不同
        java.util.Set<Long> kept = new java.util.HashSet<>();
        for (RagRerankService.Ranked r : rag.items()) {
            kept.add(r.chunkId());
        }
        // 重排给的名次和「留下但超出 topK」要从重排全量里查 ——
        // 粗排全序里的对象没有 llmRank（那是精排返回时才 set 的另一个副本）
        java.util.Map<Long, Integer> rerankRank = new java.util.HashMap<>();
        for (RagRerankService.Ranked r : rag.rerankedOrder()) {
            rerankRank.put(r.chunkId(), r.llmRank());
        }
        List<RagRerankService.Ranked> pool = rag.coarseOrder();
        for (int i = 0; i < pool.size(); i++) {
            RagRerankService.Ranked r = pool.get(i);
            FlowSession.Seg seg = new FlowSession.Seg();
            seg.setChunkId(r.chunkId());
            seg.setRecallRank(r.recallRank());
            seg.setDenseRank(r.denseRank());
            seg.setBm25Rank(r.bm25Rank());
            seg.setBaseName(r.baseName());
            seg.setSectionPath(r.sectionPath());
            seg.setCategoryName(r.categoryName());
            seg.setRrf(r.rrf());
            seg.setTermHit(r.termHit());
            seg.setCatPrior(r.catPrior());
            seg.setTopicSupport(r.topicSupport());
            seg.setCoarseScore(r.coarseScore());
            Integer llmRank = rerankRank.get(r.chunkId());
            seg.setLlmRank(llmRank);
            if (kept.contains(r.chunkId())) {
                seg.setState(FlowSession.Seg.KEPT);
            } else if (llmRank != null) {
                // 重排留下了，但排在前 k 条之外 —— 条数上限截掉的，不是模型判它不相干
                seg.setState(FlowSession.Seg.OVER);
            } else if (i < RagRerankService.LLM_MAX) {
                // 送去重排了、模型没要
                seg.setState(FlowSession.Seg.CUT);
            } else {
                // 粗排就没排进前 8，模型根本没看见
                seg.setState(FlowSession.Seg.BELOW);
            }
            String full = r.fullText() == null ? r.partText() : r.fullText();
            seg.setText(trunc(full, SEG_TEXT_MAX));
            c.getSegs().add(seg);
        }
        s.getRagCalls().add(c);
    }

    /**
     * 粗排之后真正送去重排的条数。
     *
     * <p>召回池（16）和送重排的条数（8，{@code LLM_MAX}）、最终进模型的段数（4，{@code RAG_TOP_K}）
     * 是三个不同的数，界面上只写「召回 16 → 留下 3」会让中间那一步凭空消失，
     * 看的人就会问「那 8 是什么、怎么 16 条只留下 3 条」。
     */
    private static int toRerank(RagRerankService.Result rag) {
        return Math.min(rag.coarseOrder().size(), RagRerankService.LLM_MAX);
    }

    private static String trunc(String s, int max) {
        if (s == null) {
            return "";
        }
        String one = s.replaceAll("\\s+", " ").trim();
        return one.length() <= max ? one : one.substring(0, max) + "…";
    }

    /** 比对依据时去掉空白和标点：模型抄原文常常在标点前后多一个空格，那不算编 */
    private static String squash(String s) {
        return s == null ? "" : s.replaceAll("[\\s\\p{Punct}，。、；：！？「」『』（）《》…—]", "");
    }

    private static String brief(String s) {
        if (s == null || s.isBlank()) {
            return "（空）";
        }
        String one = s.replaceAll("\\s+", " ");
        return one.length() <= 40 ? one : one.substring(0, 40) + "…";
    }

    /**
     * @param byDiseaseName 认不出症状时，允不允许退一步认病名。
     *                      问诊要允许（「我好像感冒了」也是有效的第一句）；
     *                      可调护直答那条路不能允许 —— 它只要病名给药调护，
     *                      在这儿开了层二就成了「问一半又去辨证」。
     */
    private void pickSymptoms(FlowSession s, String text, boolean byDiseaseName) {
        s.setStage(STAGE_SYMPTOM);

        // 先认部位。它不参与判定，但决定「认不出症状时怎么接话」——
        // 患者刚说了「脚」，再回一句「您哪儿不舒服」，在他听来就是没在听。
        List<BodyPartService.Hit> parts = bodyPart.match(text);
        if (!parts.isEmpty()) {
            java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(s.getBodyParts());
            parts.forEach(h -> all.add(h.name()));
            s.setBodyParts(new ArrayList<>(all));
            s.setBodyPartAlias(parts.get(0).alias());
            trace(s, "听出部位：" + BodyPartService.traceLine(parts)
                    + "（部位不是症状，只用于复述和收窄候选）", "认症状");
        }

        List<Map<String, String>> vocab = symptomVocab();
        // 有依据那条路：先按原话召回教材原文、重排筛掉不相干的，再让模型在留下来的原文里
        // 指认是哪条症状。认出来了就直接往下走；认不出（含「库里根本没有这一块」）
        // 会退到词表再试一次 —— 退的时候留痕，能看出这一次不是靠资料库认的。
        if (config.intValue(CFG_RAG_SYMPTOM, 0) == 1 && pickByRag(s, text, vocab)) {
            return;
        }
        String raw = askModel(s, "认症状（在症状词表里挑编号）",
                FlowPrompt.symptom(text, vocab), BigDecimal.ZERO, 500);
        JsonNode node = parse(raw);
        List<Map<String, String>> picked = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        if (node != null && node.path("picked").isArray()) {
            for (JsonNode n : node.path("picked")) {
                String code = n.asText("").trim();
                boolean inVocab = false;
                for (Map<String, String> v : vocab) {
                    if (v.get("code").equals(code)) {
                        inVocab = true;
                        if (picked.stream().noneMatch(p -> p.get("code").equals(code))) {
                            picked.add(v);
                        }
                    }
                }
                // 模型自己编的编号（词表里没有）要留档：这是提示词没管住它，得改提示词
                if (!inVocab) {
                    dropped.add(code);
                }
            }
        }
        s.setPicked(picked);
        if (node == null) {
            markLast(s, "返回解析不出 JSON，按「没认出症状」处理");
        } else if (picked.isEmpty()) {
            markLast(s, dropped.isEmpty()
                    ? "模型回了空数组，没认出任何症状"
                    : "编号全都不在词表里，丢弃：" + String.join("、", dropped));
        } else {
            String kept = picked.stream().map(p -> p.get("name") + "（" + p.get("code") + "）")
                    .reduce((a, b) -> a + "、" + b).orElse("");
            markLast(s, dropped.isEmpty()
                    ? "校验通过：" + kept
                    : "校验通过：" + kept + "；不在词表丢弃：" + String.join("、", dropped));
        }

        if (picked.isEmpty()) {
            // 患者常常不说症状、直接说病名（「我好像感冒了，一直打喷嚏」）。
            // 词表里没有「打喷嚏」，但「感冒」这个病在库里 —— 到这一层就认，
            // 别再拿「您哪方面不舒服」把人推回去，那等于装作不认识自己库里的病。
            if (byDiseaseName && routeByDiseaseName(s, text)) {
                return;
            }
            int miss = s.getSymMiss() + 1;
            s.setSymMiss(miss);
            trace(s, "认症状：这句话里没认出词表里的症状（第 " + miss + " 次）", "认症状");

            // 连着三句都认不出就该收口了。患者说「我要吃米饭」这种和症状无关的话，
            // 一遍问不明白是正常的，但一直用同一句反问他，他只会觉得系统坏了。
            if (miss >= 3) {
                s.setStage(STAGE_FALLBACK);
                s.setAsk(null);
                s.getTrace().add("止损收尾：连着三句都没认出症状");
                String stop = s.getBodyPartAlias() == null
                        ? "我这边没能从您的话里听出具体是哪儿不舒服。"
                        + "您可以直接说一个部位或者感觉，比如「头痛」「咳嗽」「睡不着」「拉肚子」，"
                        + "我照着这几个方向帮您理。要是说不清楚，建议直接找人工医生，别耽误。"
                        : "您说的「" + s.getBodyPartAlias() + "」我记住了，但到底怎么个难受法还没说清楚。"
                        + "只凭一句「不舒服」我没法往下判断，硬猜反而容易带偏。"
                        + "建议直接找医生当面看看，别耽误。";
                s.getTurns().add(new FlowSession.Turn("doctor", stop));
                return;
            }

            s.setStage(STAGE_SYMPTOM);
            FlowSession.Ask ask = new FlowSession.Ask();
            ask.setStage(STAGE_SYMPTOM);
            // 本轮命中了部位 → 复述 + 拆细分；本轮没命中但之前记过 → 接着问性质；
            // 一个部位都没有 → 原来的通用问法
            String q;
            if (!parts.isEmpty()) {
                q = bodyPart.askText(parts.get(0));
            } else if (s.getBodyPartAlias() != null) {
                q = "您说的「" + s.getBodyPartAlias() + "」，是怎么个不舒服法？"
                        + "疼、胀、麻、痒，还是走路、活动的时候才明显？";
            } else if (miss == 1) {
                q = "您哪方面不舒服？说个大概就行，比如头痛、咳嗽、睡不着。";
            } else {
                q = "这个我没太看明白。您说的是身体哪儿难受？比如头痛、咳嗽、睡不着、拉肚子。";
            }
            ask.setQuestion(q);
            ask.setFallback("您可以直接说哪儿难受，我帮您理一理。");
            s.setAsk(ask);
            s.getTurns().add(new FlowSession.Turn("doctor", ask.getQuestion()));
            s.getTrace().add("问（认症状）：" + ask.getQuestion());
            return;
        }

        trace(s, "认症状：" + picked.stream()
                .map(p -> p.get("name")).reduce((a, b) -> a + "、" + b).orElse(""), "认症状");

        // 只写「认症状：腹痛」等于只报结论不报依据 —— 事后问一句「凭什么」，
        // 还得回模型往来里翻上万字的提示词自己找。所以让它自己写一句理由，
        // 再把被选中那条在词表里的原样抄一份：患者说的词不在别称里的时候，
        // 一眼就能看出这是模型按「部位 + 不舒服」推的，不是拿词硬匹配上的。
        if (node != null) {
            String why = node.path("why").asText("").trim();
            s.getTrace().add("　依据：" + (why.isEmpty() ? "（模型这次没给理由）" : why));
            s.getTrace().add("　词表原样：" + picked.stream()
                    .map(p -> p.get("code") + " " + p.get("name")
                            + (p.get("oral") == null || p.get("oral").isEmpty()
                            ? "" : "（也说：" + p.get("oral") + "）"))
                    .reduce((a, b) -> a + "；" + b).orElse(""));
        }
        routeBySymptoms(s);
    }

    /**
     * 认不出症状时退一步认病名。
     *
     * <p>只认知识库里真有的病（{@code kb_base.name}）—— 患者说「感冒」，库里就有「感冒」
     * 这一本，没有理由还追问他「哪方面不舒服」。别名词典在另一张 {@code disease} 表，
     * 编号和知识库对不上（「上呼吸道感染」是它的名字，「感冒」只是别名），
     * 混着用会把同一个病当成两个，所以这里不碰。
     *
     * @return 认出了就返回 true，并把 stage 推进到层二
     */
    private boolean routeByDiseaseName(FlowSession s, String text) {
        List<Integer> ids = matchDiseaseNames(text);
        if (ids.isEmpty()) {
            return false;
        }
        Integer best = ids.get(0);

        Map<Integer, String> pool = new LinkedHashMap<>();
        pool.put(best, kb.names().get(best));
        s.setDiseasePool(pool);
        s.setSymMiss(0);
        s.getTrace().add("认症状：这句话里没有词表里的症状，但认出了病名「" + kb.names().get(best)
                + "」→ 不再追问哪儿不舒服，直接看这个病");
        enterSyndromeLayer(s);
        return true;
    }

    /**
     * 按症状落到病：反查 → 取交集 → 三条出口。
     *
     * <p>交集为空不等于「查不到」，等于「患者说的是两件事」。这两种情况的处理
     * 完全相反：前者要问他到底哪不舒服，后者要让他选先看哪个。
     */
    private void routeBySymptoms(FlowSession s) {
        List<Map<String, String>> picked = s.getPicked();
        Map<Integer, String> names = kb.names();
        Map<String, Set<Integer>> each = new LinkedHashMap<>();
        // 病 → 在「主症句」里命中了几次。一次都没有的，只是兼症捎带提了一句
        Map<Integer, Integer> primaryHits = new LinkedHashMap<>();
        // 病 → 兼症原句，剔除时写进留痕，让人能复核「凭什么说它是兼症」
        Map<Integer, String> weakWhy = new LinkedHashMap<>();
        for (Map<String, String> p : picked) {
            Set<Integer> ids = new LinkedHashSet<>();
            for (String kw : keywordsOf(p)) {
                for (Map.Entry<Integer, KbMaterialService.Mention> e : kb.mentions(kw).entrySet()) {
                    ids.add(e.getKey());
                    if (e.getValue().primary()) {
                        primaryHits.merge(e.getKey(), 1, Integer::sum);
                    } else {
                        weakWhy.putIfAbsent(e.getKey(), kw + "：" + e.getValue().snippet());
                    }
                }
            }
            each.put(p.get("name"), ids);
            s.getTrace().add("按「" + p.get("name") + "」反查病"
                    + "（拿这四个字去教材概述原文里搜，提到它的病才进候选）："
                    + (ids.isEmpty() ? "库里还没有对应的病"
                    : ids.stream().map(id -> names.getOrDefault(id, "库" + id))
                    .reduce((a, b) -> a + "、" + b).orElse("")));
        }

        // 反查不到任何病的症状不参与交集：让它掺进来会直接把交集清空，
        // 于是「一个词没入库」被误判成「两件无关的事」。
        List<Set<Integer>> effective = new ArrayList<>();
        for (Set<Integer> ids : each.values()) {
            if (!ids.isEmpty()) {
                effective.add(ids);
            }
        }

        if (effective.isEmpty()) {
            fallback(s, null, "您说的这些表现，我这边还没有对应的资料。");
            return;
        }

        Set<Integer> inter = new LinkedHashSet<>(effective.get(0));
        for (int i = 1; i < effective.size(); i++) {
            inter.retainAll(effective.get(i));
        }

        if (inter.isEmpty() && picked.size() > 1) {
            // 两件事：让他选先看哪个，另一个进挂起清单
            askChief(s, picked);
            return;
        }
        if (inter.isEmpty()) {
            // 单个症状反查为空，已经在上面的 effective 判过了，这里只剩兜底
            fallback(s, null, "您说的这个表现，我这边还没有对应的资料。");
            return;
        }

        inter = dropSecondaryOnly(s, inter, names, primaryHits, weakWhy);
        inter = narrowByBodyPart(s, inter);

        s.setPending(new ArrayList<>());
        enterDiseaseLayer(s, inter);
    }

    /**
     * 摘掉「只在兼症句里提到过这个表现」的病。
     *
     * <p>教材诊断段是固定结构：1. 主症；2. 常有 A、B、C……等症；3. 诱因。
     * 第 2 条整句都是次要表现，可它含有主症的名字，字面一命中就进候选。
     * 患者说「腰有点酸」，阳痿就凭「常有性欲下降，神疲乏力，腰酸膝软……等症」
     * 进了层一，于是模型只能拿「房事时阴茎能不能勃起」去分病 —— 患者第一句
     * 说的是腰，第二句被问性功能，体验上完全越界。而它本来就不该在候选里。
     *
     * <p>只在「有病是主症命中」时才摘。全是兼症的话原样保留，
     * 不能因为判不出主次就把整条流程打空。
     */
    private Set<Integer> dropSecondaryOnly(FlowSession s, Set<Integer> inter,
                                           Map<Integer, String> names,
                                           Map<Integer, Integer> primaryHits,
                                           Map<Integer, String> weakWhy) {
        if (inter.size() <= 1) {
            return inter;
        }
        Set<Integer> strong = new LinkedHashSet<>();
        for (Integer id : inter) {
            if (primaryHits.getOrDefault(id, 0) > 0) {
                strong.add(id);
            }
        }
        if (strong.isEmpty() || strong.size() == inter.size()) {
            return inter;
        }
        List<String> dropped = new ArrayList<>();
        for (Integer id : inter) {
            if (strong.contains(id)) {
                continue;
            }
            String why = weakWhy.getOrDefault(id, "");
            dropped.add(names.getOrDefault(id, "库" + id)
                    + (why.isEmpty() ? "" : "（" + why + "）"));
        }
        trace(s, "按主症/兼症收窄：摘掉 " + dropped.size()
                + " 个只在「常有……等症」这类兼症句里提到它的病 —— " + String.join("；", dropped)
                + "；剩下 " + strong.size() + " 个是在主症句里就写明的", "反查病");
        return strong;
    }

    /**
     * 反查出来的病再按部位收窄一层。
     *
     * <p>反查病这一步是全库搜索，跟召回时的部位收窄不联动 —— 患者说「腰」，
     * 召回已经收窄到 28 个病，反查病却还能把别的病拉进来。
     *
     * <p>只在收窄后还剩两个以上才用：掉到一个就直接进证型层，
     * 等于跳过了层一鉴别，宁可多问一屏。
     */
    private Set<Integer> narrowByBodyPart(FlowSession s, Set<Integer> inter) {
        List<Long> scope = bodyPartScope(s);
        if (scope == null || inter.size() <= 1) {
            return inter;
        }
        Set<Integer> inScope = new LinkedHashSet<>();
        for (Integer id : inter) {
            if (scope.contains(id.longValue())) {
                inScope.add(id);
            }
        }
        if (inScope.size() >= 2 && inScope.size() < inter.size()) {
            trace(s, "再按部位「" + String.join("、", s.getBodyParts())
                    + "」收窄候选病：" + inter.size() + " → " + inScope.size() + " 个", "反查病");
            return inScope;
        }
        if (inScope.isEmpty()) {
            trace(s, "部位「" + String.join("、", s.getBodyParts())
                    + "」跟反查出来的病一个都不重合，这次不缩（他说的症状比部位词更具体）", "反查病");
        }
        return inter;
    }


    private void askChief(FlowSession s, List<Map<String, String>> picked) {
        s.setStage(STAGE_CHIEF);
        FlowSession.Ask ask = new FlowSession.Ask();
        ask.setStage(STAGE_CHIEF);
        ask.setQuestion("您现在最不舒服的是哪个？");
        int i = 1;
        for (Map<String, String> p : picked) {
            FlowSession.Option o = new FlowSession.Option("c" + i++, p.get("name"));
            o.setTarget(p.get("name"));
            ask.getOptions().add(o);
        }
        s.setAsk(ask);
        s.getTurns().add(new FlowSession.Turn("doctor", ask.getQuestion()));
        s.getTrace().add("问（定主诉）：" + ask.getQuestion() + " —— 让患者从"
                + picked.stream().map(p -> p.get("name")).reduce((a, b) -> a + "、" + b).orElse("")
                + "里选先看哪个");
    }

    private void onChief(FlowSession s, String pickKey) {
        FlowSession.Ask ask = s.getAsk();
        String chosen = optionText(ask, pickKey);
        List<Map<String, String>> picked = s.getPicked();
        List<Map<String, String>> rest = new ArrayList<>();
        Map<String, String> chief = null;
        for (Map<String, String> p : picked) {
            if (p.get("name").equals(chosen)) {
                chief = p;
            } else {
                rest.add(p);
            }
        }
        if (chief == null) {
            askChief(s, picked);
            return;
        }
        s.setPending(rest);
        s.setPicked(new ArrayList<>(List.of(chief)));

        Set<Integer> ids = new LinkedHashSet<>();
        for (String kw : keywordsOf(chief)) {
            ids.addAll(kb.basesMentioning(kw));
        }
        if (ids.isEmpty()) {
            fallback(s, null, "您说的这个表现，我这边还没有对应的资料。");
            return;
        }
        enterDiseaseLayer(s, ids);
    }

    private List<String> keywordsOf(Map<String, String> symptom) {
        List<String> out = new ArrayList<>();
        String name = symptom.get("name");
        if (StringUtils.hasText(name)) {
            out.add(name);
        }
        String oral = symptom.get("oral");
        if (StringUtils.hasText(oral)) {
            for (String o : oral.split("[,，]")) {
                if (StringUtils.hasText(o)) {
                    out.add(o.trim());
                }
            }
        }
        return out;
    }

    private Set<Integer> intersectDiseases(List<Map<String, String>> picked) {
        Set<Integer> inter = null;
        for (Map<String, String> p : picked) {
            Set<Integer> ids = new LinkedHashSet<>();
            for (String kw : keywordsOf(p)) {
                ids.addAll(kb.basesMentioning(kw));
            }
            if (ids.isEmpty()) {
                continue;
            }
            if (inter == null) {
                inter = ids;
            } else {
                inter.retainAll(ids);
            }
        }
        return inter == null ? Set.of() : inter;
    }

    // ================================================================ 三、层一

    private void enterDiseaseLayer(FlowSession s, Set<Integer> ids) {
        Map<Integer, String> names = kb.names();
        Map<Integer, String> pool = new LinkedHashMap<>();
        for (Integer id : ids) {
            pool.put(id, names.getOrDefault(id, "库" + id));
        }
        s.setDiseasePool(pool);
        s.getTrace().add("层一候选病（" + pool.size() + " 个）："
                + String.join("、", pool.values()));

        if (pool.size() == 1) {
            enterSyndromeLayer(s);
            return;
        }
        s.setStage(STAGE_DISEASE);
        askDisease(s);
    }

    private void askDisease(FlowSession s) {
        List<Integer> ids = new ArrayList<>(s.getDiseasePool().keySet());
        StringBuilder candidates = new StringBuilder();
        for (Integer id : ids) {
            candidates.append(id).append(' ').append(s.getDiseasePool().get(id)).append('\n');
        }
        String materials = kb.pack(ids, List.of("disease_overview", "diagnosis", "differential"));
        String history = historyText(s);

        FlowSession.Ask ask = askModel(STAGE_DISEASE, candidates.toString(), materials, history, 6, true, s);
        if (ask == null) {
            fallback(s, diseaseName(s), "这几种情况比较接近，我这边暂时分不开。");
            return;
        }
        s.setAsk(ask);
        s.getTurns().add(new FlowSession.Turn("doctor", ask.getQuestion()));
    }

    /**
     * 层一（分病）的答题处理。
     *
     * <p>和层二同一套规则：勾了的病留下，这一屏确实问到了、但他没勾的病排除。
     * 以前这里是单选、一条选项把一个病的所有表现压成一句（「鼻子堵、流鼻涕、
     * 打喷嚏，嗓子也不舒服」），患者只有鼻塞也只能整条认，等于多认了三件没发生的事。
     */
    private void onDisease(FlowSession s, FlowSession.Ask ask, List<String> pickKeys) {
        List<FlowSession.Option> picked = new ArrayList<>();
        boolean none = false;
        boolean unknown = false;
        for (String k : pickKeys) {
            FlowSession.Option o = findOption(ask, k);
            if (o == null) {
                continue;
            }
            if (o.isNone()) {
                none = true;
            } else if (o.isUnknown()) {
                unknown = true;
            } else {
                picked.add(o);
            }
        }

        if (unknown) {
            s.getTrace().add("答（层一）：说不好 → 一条也不排除，换一屏再问");
            s.setRounds(s.getRounds() + 1);
            if (bumpUnknown(s) || s.getRounds() >= MAX_ROUNDS) {
                fallback(s, diseaseName(s), "这几种情况比较接近，我这边暂时分不开。");
                return;
            }
            askDisease(s);
            return;
        }

        // 只有「独占」的表现才有排除力：几个病都写了的表现（比如都提到头痛），
        // 患者没勾它只说明他没用这个说法，不能说明他不是其中任何一个。
        Map<String, String> body = contentMap(s, STAGE_DISEASE);
        Set<String> deniable = new LinkedHashSet<>();
        for (FlowSession.Option o : ask.getOptions()) {
            if (o.isNone() || o.isUnknown() || !StringUtils.hasText(o.getTarget())) {
                continue;
            }
            if (isExclusive(o.getQuote(), body)) {
                deniable.add(o.getTarget());
            } else {
                s.getTrace().add("　「" + o.getText() + "」几个病都写了，没勾也不排人");
            }
        }

        Map<String, Integer> hits = new LinkedHashMap<>();
        for (FlowSession.Option o : picked) {
            hits.merge(o.getTarget(), 1, Integer::sum);
        }

        if (none) {
            trace(s, "答（层一）：这些都不像 → 这一屏列出来的表现他都没有", "追问归一");
        } else {
            for (FlowSession.Option o : picked) {
                // 患者是打字回答的，这一行才有对应的往返（把自由作答归到哪几个选项上）；
                // 勾选回答没有模型参与，purpose 对不上，什么也不会挂。
                trace(s, "答（层一）：勾了「" + o.getText() + "」→ "
                        + targetName(s, STAGE_DISEASE, o.getTarget()), "追问归一");
            }
        }

        Map<Integer, String> pool = new LinkedHashMap<>();
        List<String> dropped = new ArrayList<>();
        for (Map.Entry<Integer, String> e : s.getDiseasePool().entrySet()) {
            String key = String.valueOf(e.getKey());
            if (hits.containsKey(key) || !deniable.contains(key)) {
                pool.put(e.getKey(), e.getValue());
            } else {
                dropped.add(e.getValue());
                s.getExcludedDiseases().add(new FlowSession.Excluded(key, null,
                        none ? "这些都不像" : "这一条没勾"));
            }
        }
        s.setDiseasePool(pool);
        if (!dropped.isEmpty()) {
            s.getTrace().add("排除（层一）：" + String.join("、", dropped)
                    + "（共 " + dropped.size() + " 个，患者说没有对应的表现）");
        }

        s.setRounds(s.getRounds() + 1);
        if (pool.isEmpty()) {
            fallback(s, null, "您说的这些和常见的几种情况都不太一样。");
            return;
        }
        if (pool.size() == 1) {
            enterSyndromeLayer(s);
            return;
        }
        // 他在这一屏勾了不止一个病的表现：两个情况可能同时存在（感冒本来就会头痛）。
        // 层一的任务只是把不属于本主诉的病排掉，不必在这儿二选一；
        // 但层二得挂在某一个病上，所以按勾中的条数取最多的那个往下走，
        // 另一个就此打住，不再拿它的证型去问。
        if (hits.size() > 1) {
            String best = null;
            int max = 0;
            for (Map.Entry<String, Integer> e : hits.entrySet()) {
                if (e.getValue() > max) {
                    best = e.getKey();
                    max = e.getValue();
                }
            }
            List<Integer> others = new ArrayList<>();
            for (Integer id : pool.keySet()) {
                if (best == null || !best.equals(String.valueOf(id))) {
                    others.add(id);
                }
            }
            List<String> dropped2 = new ArrayList<>();
            for (Integer id : others) {
                dropped2.add(pool.remove(id));
            }
            s.setDiseasePool(pool);
            s.getTrace().add("两个病都有他勾中的表现，按勾中条数取「"
                    + (best == null ? "" : pool.values().iterator().next()) + "」继续辨，"
                    + String.join("、", dropped2) + " 记为可能同时存在，不再追问");
            enterSyndromeLayer(s);
            return;
        }
        if (s.getRounds() >= MAX_ROUNDS) {
            fallback(s, diseaseName(s), "这几种情况比较接近，我这边暂时分不开。");
            return;
        }
        askDisease(s);
    }

    // ================================================================ 四、层二

    private void enterSyndromeLayer(FlowSession s) {
        Integer baseId = s.getDiseasePool().keySet().iterator().next();
        List<FlowSession.Sx> all = kb.syndromes(baseId);
        if (all.isEmpty()) {
            fallback(s, s.getDiseasePool().get(baseId), "这个病我这边还没切出证型资料。");
            return;
        }
        s.setSyndromePool(new ArrayList<>(all));
        s.getTrace().add("进入层二：定病「" + s.getDiseasePool().get(baseId) + "」，"
                + "该病共 " + all.size() + " 个证型");
        if (all.size() == 1) {
            conclude(s);
            return;
        }
        s.setStage(STAGE_SYNDROME);
        askSyndrome(s);
    }

    private void askSyndrome(FlowSession s) {
        List<FlowSession.Sx> pool = s.getSyndromePool();
        if (pool.size() == 1) {
            conclude(s);
            return;
        }
        StringBuilder candidates = new StringBuilder();
        for (FlowSession.Sx sx : pool) {
            candidates.append(sx.getChunkId()).append(' ').append(sx.getName()).append('\n');
        }
        String materials = kb.packSyndromes(pool);
        String history = historyText(s);

        FlowSession.Ask ask = askModel(STAGE_SYNDROME, candidates.toString(), materials, history, 8, true, s);
        if (ask == null) {
            fallback(s, diseaseName(s), "这几种类型比较接近，我这边暂时分不开。");
            return;
        }
        s.setAsk(ask);
        s.getTurns().add(new FlowSession.Turn("doctor", ask.getQuestion()));
    }

    /**
     * 层二答题：一屏多选。
     *
     * <p>患者勾了的 = 他确认有的表现 → 一条一条记进证据，这些候选本轮不动；
     * 没勾的才是「我没有」，才排除。
     *
     * <p>「这一屏问到了没有」这个限定不能省：一屏最多 8 条选项，9 个证型常有一两个
     * 上不了屏。没上屏的候选患者根本没看见，绝不能当成默认否认 —— 上一版
     * 「选一条就排掉其余八个」的一问定生死，就是这么来的。
     */
    private void onSyndrome(FlowSession s, FlowSession.Ask ask, List<String> pickKeys) {
        List<FlowSession.Option> picked = new ArrayList<>();
        boolean none = false;
        boolean unknown = false;
        for (String k : pickKeys) {
            FlowSession.Option o = findOption(ask, k);
            if (o == null) {
                continue;
            }
            if (o.isNone()) {
                none = true;
            } else if (o.isUnknown()) {
                unknown = true;
            } else {
                picked.add(o);
            }
        }

        // 这一屏是确认屏：勾了补一条依据，没勾（含「说不好」）也不推翻原判断，
        // 所以绝不能走下面的排除逻辑 —— 那不是排除，是确认。
        if (ask.isConfirm()) {
            onConfirm(s, picked);
            return;
        }

        // 说不好：一条都不排除，换一屏再问；连着两次问不出东西就收口
        if (unknown) {
            s.getTrace().add("答（层二）：说不好 → 一条也不排除，换一屏再问");
            s.setRounds(s.getRounds() + 1);
            if (bumpUnknown(s) || s.getRounds() >= MAX_ROUNDS) {
                fallback(s, diseaseName(s), "这几种类型比较接近，我这边暂时分不开。");
                return;
            }
            askSyndrome(s);
            return;
        }

        // 这一屏里哪些候选「能被否认」：只有它自己独占的表现，没勾才有排除力。
        // 一条表现几个证型都写了（比如都有「头痛」），患者没勾它，只能说明他没用这个词，
        // 不能说明他不是其中任何一个 —— 这种选项留着加证据可以，拿来排人要出假阴性。
        Map<String, String> body = contentMap(s, STAGE_SYNDROME);
        Set<String> deniable = new LinkedHashSet<>();
        for (FlowSession.Option o : ask.getOptions()) {
            if (o.isNone() || o.isUnknown() || !StringUtils.hasText(o.getTarget())) {
                continue;
            }
            if (isExclusive(o.getQuote(), body)) {
                deniable.add(o.getTarget());
            } else {
                s.getTrace().add("　「" + o.getText() + "」在几个证型里都写了，没勾也不排人");
            }
        }
        Set<String> hit = new LinkedHashSet<>();
        for (FlowSession.Option o : picked) {
            hit.add(o.getTarget());
        }

        if (none) {
            s.getTrace().add("答（层二）：这些都不像 → 这一屏列出来的表现他都没有");
        } else {
            for (FlowSession.Option o : picked) {
                s.getEvidences().add(new FlowSession.Evidence(o.getTarget(), o.getQuote(),
                        o.getText(), s.getRounds()));
                s.getTrace().add("答（层二）：勾了「" + o.getText() + "」→ 记一条证据，指向「"
                        + targetName(s, STAGE_SYNDROME, o.getTarget()) + "」");
            }
        }

        List<FlowSession.Sx> left = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        for (FlowSession.Sx sx : s.getSyndromePool()) {
            String id = String.valueOf(sx.getChunkId());
            if (hit.contains(id) || !deniable.contains(id)) {
                left.add(sx);
            } else {
                dropped.add(sx.getName());
                s.getExcludedSyndromes().add(new FlowSession.Excluded(id, null,
                        none ? "这些都不像" : "这一条没勾"));
            }
        }
        s.setSyndromePool(left);
        if (!dropped.isEmpty()) {
            s.getTrace().add("排除（层二）：" + String.join("、", dropped)
                    + "（共 " + dropped.size() + " 个，患者说没有对应的表现）");
        }

        s.setRounds(s.getRounds() + 1);
        if (s.getSyndromePool().isEmpty()) {
            fallback(s, diseaseName(s), "您说的这些和常见的几种类型都不太一样。");
            return;
        }
        if (s.getSyndromePool().size() == 1) {
            // 只剩一个就先别急着下结论：这时候依据往往只有一条，结论里会写
            // 「目前对上的还只有这一条」。再问一屏这个证型另外几条特有表现，
            // 勾了把依据补到两三条；他已经走到这一步，本来就只剩这一种可能，
            // 所以不勾也不推翻。只补一次，且要给止损留一轮。
            FlowSession.Sx only = s.getSyndromePool().get(0);
            // 依据已经够三条就别再问 —— 结论里不会再写「只有这一条」，
            // 这时候多一屏只是把患者拖住。
            boolean thin = distinctEvidences(s).size() < 3;
            if (!s.isConfirmAsked() && thin && s.getRounds() < MAX_ROUNDS) {
                s.setConfirmAsked(true);
                FlowSession.Ask confirm = askConfirm(only, s);
                if (confirm != null) {
                    s.setAsk(confirm);
                    s.getTurns().add(new FlowSession.Turn("doctor", confirm.getQuestion()));
                    s.getTrace().add("只剩「" + only.getName() + "」一个，依据还薄 → 先问一屏确认"
                            + "（勾了加依据，不勾不推翻）");
                    return;
                }
                s.getTrace().add("剩「" + only.getName() + "」一个，但没有可问的新表现 → 直接出结论");
            }
            conclude(s);
            return;
        }
        // 这一屏一个人都没排掉，而且剩下的候选他全都勾了：再问同一批表现，结果还是这样。
        // 不硬判一个，也不空手回去 —— 按「两个都可能」收口。
        if (dropped.isEmpty() && !picked.isEmpty()
                && hit.size() >= s.getSyndromePool().size()) {
            settle(s);
            return;
        }
        if (s.getRounds() >= MAX_ROUNDS) {
            fallback(s, diseaseName(s), "这几种类型比较接近，我这边暂时分不开。");
            return;
        }
        askSyndrome(s);
    }

    /**
     * 确认屏答题：只加依据，不做排除。
     *
     * <p>没有勾（含「这些都没有」「说不好」）什么都不改 —— 他已经逐层排到只剩这一个，
     * 这时候因为一条常见表现没勾就翻案，等于让最后一句否掉前面所有依据。
     */
    private void onConfirm(FlowSession s, List<FlowSession.Option> picked) {
        s.setRounds(s.getRounds() + 1);
        if (picked.isEmpty()) {
            s.getTrace().add("答（确认屏）：没有勾 → 原判断不变，直接出结论");
        } else {
            for (FlowSession.Option o : picked) {
                s.getEvidences().add(new FlowSession.Evidence(o.getTarget(), o.getQuote(),
                        o.getText(), s.getRounds()));
                s.getTrace().add("答（确认屏）：勾了「" + o.getText() + "」→ 补一条依据，判断不变");
            }
        }
        conclude(s);
    }

    // ================================================================ 五、出题与校验

    /**
     * 「放在哪一屏都成立」的问话，等于没问。
     *
     * <p>只在句首拦：像「除了头痛，有没有下面这些情况？」这种带了内容的放行，
     * 真正要拦的是从头到尾只有一句通用话的。
     */
    private static final String[] GENERIC_ASK_HEADS = {
            "下面这些情况", "下列情况", "下面哪种", "下列哪种", "以下情况", "以下哪",
            "请选择", "请勾选", "上述情况", "以上情况"
    };

    private boolean isGenericAsk(String q) {
        if (!StringUtils.hasText(q) || q.length() < 6) {
            return true;
        }
        String head = q.replaceAll("^[\\s「『\"'（(]+", "");
        for (String t : GENERIC_ASK_HEADS) {
            if (head.startsWith(t)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 本地拼的问句。模型两次都写通用句时的兜底 —— 不换就两屏一模一样。
     * 按轮次换一句，至少让患者看出「这次问的是新的」。
     */
    private String localAsk(String stage, FlowSession s) {
        String chief = chiefName(s);
        String who = StringUtils.hasText(chief) ? "「" + chief + "」" : "这种情况";
        String[] pool = STAGE_DISEASE.equals(stage)
                ? new String[]{
                    "除了" + who + "，还有没有下面这些情况？",
                    who + "之外，这些情况您有吗？"}
                : new String[]{
                    "您的" + (StringUtils.hasText(chief) ? chief : "不舒服") + "，有没有下面这些感觉？",
                    "再说说" + who + "，这几种情况有吗？",
                    "关于" + who + "，下面这些您占了几条？"};
        return pool[Math.floorMod(s.getRounds(), pool.length)];
    }

    /** 患者第一句认出的主诉名，用来拼问句 */
    private String chiefName(FlowSession s) {
        if (s.getPicked().isEmpty()) {
            return "";
        }
        String n = s.getPicked().get(0).get("name");
        return n == null ? "" : n.trim();
    }

    /**
     * 调模型出一问，再过两道校验。
     *
     * <p>校验不过就重试一次；两次都不过返回 null，由调用方走兜底。
     * 宁可说「分不开」，也不采信一条找不到出处的依据。
     */
    private FlowSession.Ask askModel(String stage, String candidates, String materials,
                                     String history, int maxOptions, boolean multi, FlowSession s) {
        String prompt = FlowPrompt.ask(stage, candidates, materials, history, maxOptions, multi);
        return buildAsk(prompt, stage, maxOptions, multi, s);
    }

    /**
     * 确认屏：同一套出题与校验，只换提示词。
     *
     * <p>多出来的那一步是「去重」：模型常常把上一屏问过的表现换个说法再问一次，
     * 患者会以为系统在绕圈子。这里按 quote 和已记证据互相包含来剔，
     * 剔光了就返回 null，调用方直接出结论 —— 宁可不问，也不拿旧问题凑数。
     */
    private FlowSession.Ask askConfirm(FlowSession.Sx sx, FlowSession s) {
        String candidates = sx.getChunkId() + " " + sx.getName() + "\n";
        String materials = kb.packSyndromes(new ArrayList<>(List.of(sx)));
        String prompt = FlowPrompt.confirm(candidates, materials, historyText(s), 5);
        // 这一屏的选项马上会被记进「问过的原文」，但确认屏要比的是它之前那些屏，
        // 不然它会被自己的选项挡住、一条都留不下。先记个位置，等出完题再退回去。
        int mark = s.getAskedQuotes().size();
        int markLabel = s.getAskedLabels().size();
        FlowSession.Ask ask = buildAsk(prompt, STAGE_SYNDROME, 5, true, s);
        if (ask == null) {
            return null;
        }
        ask.setConfirm(true);
        while (s.getAskedQuotes().size() > mark) {
            s.getAskedQuotes().remove(s.getAskedQuotes().size() - 1);
        }
        while (s.getAskedLabels().size() > markLabel) {
            s.getAskedLabels().remove(s.getAskedLabels().size() - 1);
        }

        List<FlowSession.Option> kept = new ArrayList<>();
        for (FlowSession.Option o : ask.getOptions()) {
            if (o.isNone() || o.isUnknown()) {
                kept.add(o);
                continue;
            }
            if (alreadyAsked(s, o.getQuote(), o.getText())) {
                s.getTrace().add("　「" + o.getText() + "」上一屏问过了，确认屏不再问一遍");
                continue;
            }
            kept.add(o);
        }
        int k = 1;
        for (FlowSession.Option o : kept) {
            o.setKey("o" + k++);
        }
        ask.setOptions(kept);
        return ask.getOptions().stream().anyMatch(o -> !o.isNone() && !o.isUnknown()) ? ask : null;
    }

    /**
     * 这条表现是不是已经问过、或者已经记过证据。
     *
     * <p>两个来源都要查：勾过的记在 evidences 里，问过没勾的只留在 askedQuotes。
     * 按原文互相包含判 —— 同一件事两屏引的原文长短常不一样
     * （「头痛隐隐，时发时止」 vs 「头痛隐隐，时发时止，遇劳则加重」），
     * 只比相等挡不住。
     */
    private boolean alreadyAsked(FlowSession s, String quote, String text) {
        // 原文对原文、文案对文案，各比各的。混着比会两头落空：
        // 确认屏引「无汗」，上一屏引「无汗，头痛，肢体酸楚」—— 长短不一；
        // 而患者看到的那句「身上不出汗」和原文根本不像。
        List<String> quotes = new ArrayList<>(s.getAskedQuotes());
        for (FlowSession.Evidence e : s.getEvidences()) {
            if (StringUtils.hasText(e.getQuote())) {
                quotes.add(e.getQuote());
            }
        }
        for (String old : quotes) {
            if (sameOrNested(old, quote)) {
                return true;
            }
        }
        for (String old : s.getAskedLabels()) {
            if (sameOrNested(old, text)) {
                return true;
            }
        }
        // 患者点过的那条，文案也算问过
        for (FlowSession.Evidence e : s.getEvidences()) {
            if (sameOrNested(e.getPatientSaid(), text)) {
                return true;
            }
        }
        return false;
    }

    /** 去空白后相等，或一方包含另一方（够长才算，避免「头痛」吃遍天下） */
    private boolean sameOrNested(String a, String b) {
        String x = normalize(a);
        String y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) {
            return false;
        }
        if (x.equals(y)) {
            return true;
        }
        if (x.length() >= 3 && y.contains(x)) {
            return true;
        }
        return y.length() >= 3 && x.contains(y);
    }

    private FlowSession.Ask buildAsk(String prompt, String stage, int maxOptions,
                                     boolean multi, FlowSession s) {
        for (int attempt = 0; attempt < 2; attempt++) {
            String raw = askModel(s, attempt == 0 ? "出追问（按候选切片设计这一屏）"
                            : "出追问·重出（上一遍问法太笼统）",
                    prompt, attempt == 0 ? BigDecimal.ZERO : new BigDecimal("0.3"), 900);
            JsonNode node = parse(raw);
            if (node == null) {
                markLast(s, "返回解析不出 JSON，" + (attempt == 0 ? "重出一遍" : "放弃这一屏"));
                continue;
            }
            FlowSession.Ask ask = new FlowSession.Ask();
            ask.setStage(stage);
            ask.setMulti(multi);
            ask.setThinking(node.path("thinking").asText(""));
            ask.setUnclear(node.path("sayUnclear").asBoolean(false));

            // 问句笼统就重出一遍。模型很爱写「下面这些情况，您有哪几个？」
            // 这种放在哪一屏都成立的句子 —— 患者连着两屏看到一模一样的话，
            // 会以为自己刚才那句没发出去。第一次重试，第二次不再耗时间，本地拼一句。
            String q = node.path("ask").asText("").trim();
            if (isGenericAsk(q)) {
                if (attempt == 0) {
                    markLast(s, "问法太笼统：「" + q + "」，这一屏作废重出");
                    s.getTrace().add("　问法太笼统（「" + q + "」），让它换个指向内容的问法重出");
                    continue;
                }
                String fixed = localAsk(stage, s);
                markLast(s, "问法还是笼统，换成本地拼的：「" + fixed + "」");
                s.getTrace().add("　问法还是笼统，换成本地拼的：「" + fixed + "」");
                q = fixed;
            } else {
                markLast(s, "采纳这一屏：" + q);
            }
            ask.setQuestion(q);

            Map<String, String> body = contentMap(s, stage);

            int i = 1;
            for (JsonNode o : node.path("options")) {
                String target = o.path("target").asText("").trim();
                String quote = o.path("quote").asText("").trim();
                String text = o.path("text").asText("").trim();
                if (target.isEmpty() || text.isEmpty()) {
                    ask.getRejects().add("选项缺 target 或 text");
                    continue;
                }
                if (!inPool(s, stage, target)) {
                    ask.getRejects().add("编号不在候选里：" + target);
                    continue;
                }
                if (!StringUtils.hasText(quote)) {
                    ask.getRejects().add("选项没有引用原文：" + text);
                    continue;
                }
                if (!exists(quote, body, target)) {
                    ask.getRejects().add("引用在原文里找不到：" + quote);
                    continue;
                }
                FlowSession.Option opt = new FlowSession.Option("o" + i++, text);
                opt.setTarget(target);
                opt.setQuote(quote);
                ask.getOptions().add(opt);
            }

            if (!ask.getOptions().isEmpty()) {
                // 模型经常无视条数上限：让它「最多 8 条」，它能把 9 个证型拆成 25 条。
                // 一屏超过一打，患者就开始滑着看、随手勾，多选就失去意义了。
                // 这里按候选轮转压缩到 12 条：每个候选先留一条，再补第二条，
                // 保证「一个候选都没覆盖到」不会因为截断发生。
                if (ask.getOptions().size() > MAX_OPTIONS_ON_SCREEN) {
                    ask.setOptions(trimToLimit(ask.getOptions(), MAX_OPTIONS_ON_SCREEN));
                    int k = 1;
                    for (FlowSession.Option o : ask.getOptions()) {
                        o.setKey("o" + k++);
                    }
                    i = ask.getOptions().size() + 1;
                    s.getTrace().add("　模型出得太细，按候选轮转压到 "
                            + MAX_OPTIONS_ON_SCREEN + " 条（每个候选至少留一条）");
                }
                ask.getOptions().add(noneOption(i++, ask.isMulti()));
                ask.getOptions().add(unknownOption(i));
                ask.setQuestion(ask.getQuestion().isEmpty() ? "下列哪种情况更像您？" : ask.getQuestion());
                recordAsk(s, stage, ask);
                return ask;
            }
            log.warn("出题校验全失败（第{}次）：stage={} rejects={}", attempt + 1, stage, ask.getRejects());
            for (String r : ask.getRejects()) {
                s.getTrace().add("校验拦下（" + layerName(stage) + "）：" + r);
            }
        }
        return null;
    }

    /** 各阶段的称呼，写进留痕用 */
    private String layerName(String stage) {
        if (STAGE_DISEASE.equals(stage)) {
            return "层一·分病";
        }
        if (STAGE_SYNDROME.equals(stage)) {
            return "层二·辨证";
        }
        if (STAGE_CHIEF.equals(stage)) {
            return "定主诉";
        }
        return "认症状";
    }

    /** 编号 → 候选名字：留痕里要说清「这一条选项挂在谁身上」 */
    private String targetName(FlowSession s, String stage, String target) {
        if (STAGE_DISEASE.equals(stage)) {
            return s.getDiseasePool().getOrDefault(parseInt(target), target);
        }
        for (FlowSession.Sx sx : s.getSyndromePool()) {
            if (String.valueOf(sx.getChunkId()).equals(target)) {
                return sx.getName();
            }
        }
        return target;
    }

    /** 这一屏问了什么、每条选项挂在谁身上、模型为什么这么问 —— 一次记全 */
    private void recordAsk(FlowSession s, String stage, FlowSession.Ask ask) {
        trace(s, "问（" + layerName(stage) + "）：" + ask.getQuestion(), "出追问");
        if (ask.isMulti()) {
            s.getTrace().add("　这一屏是多选：勾了的算有，没勾的算没有");
        }
        if (StringUtils.hasText(ask.getThinking())) {
            s.getTrace().add("　模型的理由：" + ask.getThinking().trim());
        }
        int i = 1;
        for (FlowSession.Option o : ask.getOptions()) {
            if (o.isNone() || o.isUnknown()) {
                continue;
            }
            // 留两份「问过的」：原文和文案分开记 —— 确认屏靠它们避免把患者
            // 已经答过「没有」的表现，换个说法再问一遍
            if (StringUtils.hasText(o.getQuote())) {
                s.getAskedQuotes().add(o.getQuote());
            }
            if (StringUtils.hasText(o.getText())) {
                s.getAskedLabels().add(o.getText());
            }
            s.getTrace().add("　选项" + (i++) + "：" + o.getText()
                    + " → " + targetName(s, stage, o.getTarget())
                    + "（原文：" + o.getQuote() + "）");
        }
    }

    /**
     * 按候选轮转压缩选项：先每个候选留一条，再补第二条、第三条，直到够数。
     *
     * <p>不能简单砍尾巴：那样排在后面的候选会整批消失，它们一个选项都没有、
     * 也就永远不会被排除，问诊会白绕一圈。轮转能保证「每个候选至少一条」。
     * 压完按原顺序排回去，同一候选的几条仍然相邻，患者读到的还是分组。
     */
    private List<FlowSession.Option> trimToLimit(List<FlowSession.Option> opts, int limit) {
        Map<String, List<FlowSession.Option>> byTarget = new LinkedHashMap<>();
        for (FlowSession.Option o : opts) {
            byTarget.computeIfAbsent(o.getTarget(), k -> new ArrayList<>()).add(o);
        }
        List<FlowSession.Option> out = new ArrayList<>();
        int round = 0;
        boolean added = true;
        while (out.size() < limit && added) {
            added = false;
            for (List<FlowSession.Option> group : byTarget.values()) {
                if (round < group.size() && out.size() < limit) {
                    out.add(group.get(round));
                    added = true;
                }
            }
            round++;
        }
        out.sort((a, b) -> Integer.compare(opts.indexOf(a), opts.indexOf(b)));
        return out;
    }

    private FlowSession.Option noneOption(int i, boolean multi) {
        // 多选屏上他勾的是「我有」，「这些都没有」比「都不像」更像人话
        FlowSession.Option o = new FlowSession.Option("o" + i, multi ? "这些都没有" : "这些都不像");
        o.setNone(true);
        return o;
    }

    private FlowSession.Option unknownOption(int i) {
        FlowSession.Option o = new FlowSession.Option("o" + i, "说不好");
        o.setUnknown(true);
        return o;
    }

    private boolean inPool(FlowSession s, String stage, String target) {
        if (STAGE_DISEASE.equals(stage)) {
            return s.getDiseasePool().containsKey(parseInt(target));
        }
        for (FlowSession.Sx sx : s.getSyndromePool()) {
            if (String.valueOf(sx.getChunkId()).equals(target)) {
                return true;
            }
        }
        return false;
    }

    /** quote 必须能在 target 对应的那段正文里原样找到 */
    private boolean exists(String quote, Map<String, String> body, String target) {
        String content = body.get(target);
        return content != null && normalize(content).contains(normalize(quote));
    }

    /**
     * quote 是否只在一个候选里出现。
     *
     * <p>只有独占项才有排除力：一条「您头痛吗」在九个证型里都有，
     * 患者答「是」一个都排不掉，问了等于没问。
     */
    private boolean isExclusive(String quote, Map<String, String> body) {
        if (!StringUtils.hasText(quote)) {
            return false;
        }
        String q = normalize(quote);
        int hit = 0;
        for (String c : body.values()) {
            if (normalize(c).contains(q)) {
                hit++;
            }
        }
        return hit == 1;
    }

    /** 编号 → 该候选的正文。层一是病，层二是证型 */
    private Map<String, String> contentMap(FlowSession s, String stage) {
        Map<String, String> m = new LinkedHashMap<>();
        if (STAGE_DISEASE.equals(stage)) {
            for (Integer id : s.getDiseasePool().keySet()) {
                m.put(String.valueOf(id), kb.pack(List.of(id),
                        List.of("disease_overview", "diagnosis", "differential")));
            }
        } else {
            for (FlowSession.Sx sx : s.getSyndromePool()) {
                m.put(String.valueOf(sx.getChunkId()), sx.getContent() == null ? "" : sx.getContent());
            }
        }
        return m;
    }

    // ================================================================ 六、结论

    private void conclude(FlowSession s) {
        conclude(s, s.getSyndromePool().get(0), null);
    }

    /**
     * 分不开了，但每个候选都有患者亲口确认过的依据。
     *
     * <p>这时不该硬判一个、也不该空手说「分不开」：患者把两个证型的标志性表现都认了，
     * 说明两种可能确实同时在。取依据最多的那个当主证，另一个作为「同时也有」说出来，
     * 让医生面诊时分轻重 —— 这比在两者之间猜一个要诚实，也比不说更有用。
     */
    private void settle(FlowSession s) {
        Map<String, Integer> count = new LinkedHashMap<>();
        for (FlowSession.Evidence e : distinctEvidences(s)) {
            count.merge(e.getTarget(), 1, Integer::sum);
        }
        FlowSession.Sx best = null;
        int bestN = -1;
        for (FlowSession.Sx sx : s.getSyndromePool()) {
            int n = count.getOrDefault(String.valueOf(sx.getChunkId()), 0);
            if (n > bestN) {
                best = sx;
                bestN = n;
            }
        }
        String second = null;
        for (FlowSession.Sx sx : s.getSyndromePool()) {
            if (best != null && !sx.getChunkId().equals(best.getChunkId())) {
                second = toPatientName(sx.getName(), s.getDiseasePool().values().iterator().next());
                break;
            }
        }
        s.getTrace().add("收敛：剩下的候选都被患者确认过，分不出唯一一个 → 取依据最多的当主证"
                + (second == null ? "" : "，另一个作为「同时也有」说出来"));
        conclude(s, best, second);
    }

    private void conclude(FlowSession s, FlowSession.Sx sx, String secondary) {
        Integer baseId = s.getDiseasePool().keySet().iterator().next();
        String disease = s.getDiseasePool().get(baseId);

        FlowSession.Result r = new FlowSession.Result();
        r.setDisease(disease);
        r.setSyndrome(sx.getName());
        r.setPatientName(toPatientName(sx.getName(), disease));
        r.setSecondary(secondary);

        // 同一件事可能在两屏里各勾过一次，而且两屏引用的原文长短不同
        // （一屏引「头痛隐隐，时发时止」，另一屏引「头痛隐隐，时发时止，遇劳则加重」）。
        // 所以不只比对整串，还要比对包含关系 —— 否则结论段的依据会把同一件事念两遍。
        for (FlowSession.Evidence e : distinctEvidences(s)) {
            String said = cleanEvidence(e.getPatientSaid());
            if (StringUtils.hasText(said)) {
                r.getEvidences().add(said);
            }
        }
        // 调护教材原文一句就是三四十字，列表化之后条数越多越像一堵墙。
        // 四条是患者肯读完的上限，多的在后台全文里能看到。
        r.setCareItems(pickCare(s, baseId, sx.getName(), 4));
        r.setWarnings(trimItems(kb.redFlags(baseId), 4));
        r.setDisclaimer("以上是根据您的描述做的判断，具体还需要医生确认。");
        r.setBlocks(buildBlocks(r));
        r.setText(render(r));

        s.getTrace().add("结论：" + (StringUtils.hasText(r.getPatientName()) ? r.getPatientName() : r.getSyndrome())
                + "（依据 " + r.getEvidences().size() + " 条"
                + (StringUtils.hasText(r.getSecondary()) ? "，另有次证「" + r.getSecondary() + "」" : "")
                + "）");

        s.setResult(r);
        s.setStage(STAGE_RESULT);
        s.setAsk(null);
        s.getTurns().add(new FlowSession.Turn("doctor", r.getText()));
    }

    /**
     * 证型名 → 患者话。
     *
     * <p>只做两条无风险的替换：去掉尾字「证」，把「束表 / 犯表 / 伤表 / 袭表」
     * 这类结构术语换成「感冒」。翻不出来的（肝阳上亢、中气下陷）原样保留，
     * 由结论段的表述兜住，不在字面上硬解释病机。
     */
    private String toPatientName(String syndromeName, String disease) {
        if (!StringUtils.hasText(syndromeName)) {
            return disease;
        }
        // 切片路径的末段常带序号（「1.风寒头痛」），编号对患者没有意义
        String n = syndromeName.trim().replaceAll("^\\d+\\s*[\\.、．]\\s*", "");
        n = n.replaceAll("证$", "");
        n = n.replaceAll("(束表|犯表|伤表|袭表|外袭)$", "感冒");
        return n;
    }

    /**
     * 证据文案清洗：选项如果是「没有，主要是胀痛」这种回答式，结论段只取后半句。
     *
     * <p>提示词已经要求写成陈述式，这里是兜底 —— 模型偶尔还是会写成回答式，
     * 而这段文字会原样出现在患者看的结论里。
     */
    private String cleanEvidence(String said) {
        if (!StringUtils.hasText(said)) {
            return "";
        }
        String s = said.trim();
        int cut = -1;
        if (s.startsWith("没有") || s.startsWith("不是") || s.startsWith("有，") || s.startsWith("有,")) {
            cut = Math.max(s.indexOf('，'), s.indexOf(','));
        }
        if (cut > 0 && cut < s.length() - 1) {
            return s.substring(cut + 1).trim();
        }
        return s;
    }

    /**
     * 去重后的证据：同一件事被两屏各问过一次，只留一条。
     *
     * <p>判据是「引用的原文互相包含」而不是字面相等 —— 两屏引的原文往往一长一短
     * （「头痛隐隐，时发时止」 vs 「头痛隐隐，时发时止，遇劳则加重」），
     * 只比相等挡不住。四字以上才比对，短片段（「头痛」）做包含会误吞别的证据。
     */
    private List<FlowSession.Evidence> distinctEvidences(FlowSession s) {
        List<FlowSession.Evidence> out = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (FlowSession.Evidence e : s.getEvidences()) {
            String key = normalize(StringUtils.hasText(e.getQuote()) ? e.getQuote() : e.getPatientSaid());
            boolean dup = false;
            if (key.length() >= 4) {
                for (String old : seen) {
                    if (old.contains(key) || key.contains(old)) {
                        dup = true;
                        break;
                    }
                }
            }
            if (dup) {
                continue;
            }
            seen.add(key);
            out.add(e);
        }
        return out;
    }

    /**
     * 结论卡片分块。
     *
     * <p>患者看到的顺序是固定的：凭什么 → 有没有另一种可能 → 平时怎么办 → 什么时候别等了。
     * 「是什么」不占一块 —— 它已经是大字标题，再写一遍「您这个情况最符合『气虚感冒』」
     * 只是在标题下面把标题念一次。
     */
    private List<FlowSession.Block> buildBlocks(FlowSession.Result r) {
        List<FlowSession.Block> out = new ArrayList<>();

        if (!r.getEvidences().isEmpty()) {
            out.add(FlowSession.Block.list("判断依据", r.getEvidences()));
            if (r.getEvidences().size() == 1) {
                out.add(FlowSession.Block.note("目前对上的还只有这一条，上面的说法是个倾向。"));
            }
        } else {
            out.add(FlowSession.Block.para("从您说的这些里，能对上的线索还不多，下面只是个大方向。"));
        }

        // 两个证型的表现都认了：不硬判，也不装作只剩一个。说清「同时也有」，
        // 让患者知道这不是漏判，是需要医生面诊分轻重。
        if (StringUtils.hasText(r.getSecondary())) {
            out.add(FlowSession.Block.note("另外，您说的这些里也有「" + r.getSecondary()
                    + "」的表现，这两种情况有可能同时存在，主次还要医生面诊才能分。"));
        }

        if (!r.getCareItems().isEmpty()) {
            out.add(FlowSession.Block.steps("平时可以这样调", r.getCareItems()));
        }

        if (!r.getWarnings().isEmpty()) {
            out.add(FlowSession.Block.caution("出现这些情况，别再等", r.getWarnings()));
        }
        return out;
    }

    /**
     * 条目收尾：去重、去掉尾部标点、限条数。
     *
     * <p>调护原文里同一句话常在两段里各出现一次；句子自带句号句号，进了列表
     * 每条末尾都顶一个标点，读起来像没写完。
     */
    private List<String> trimItems(List<String> items, int max) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String it : items) {
            if (!StringUtils.hasText(it)) {
                continue;
            }
            String t = it.trim().replaceAll("[。；;，,、\\s]+$", "");
            if (t.length() < 4) {
                continue;
            }
            if (!seen.add(normalize(t))) {
                continue;
            }
            out.add(t);
            if (out.size() >= max) {
                break;
            }
        }
        return out;
    }

    /**
     * 调护取数：教材的调护按病统一写、通篇不分证型，但条目里常常点了某个证型的名
     * （「肝阳上亢所致」「瘀血阻滞者」「风热感冒者」）。结论不是它的时候，
     * 这条往前排只会让患者对号入座到别的证型上。
     *
     * <p>处理方式是「后置」，不是删除 —— 原文就这么几句，删了等于改教材。
     * 同一病里点自己名的排最前，中性条目居中，点别人名的垫底，各组内部保持原文顺序。
     */
    private List<String> pickCare(FlowSession s, Integer baseId, String syndromeName, int limit) {
        List<String> all = kb.careItems(baseId);
        if (all.isEmpty()) {
            // 调护空着不影响结论，但患者会看到「平时可以这样调」下面一片空白，
            // 得能在日志里查到是哪个病缺调护片
            log.warn("调护取不到原文：base={} 证型={}（这个病可能没切出「调护预防」分类）", baseId, syndromeName);
            return all;
        }

        // 每个证型名生成三个识别词（全名、前三字、前两字），条目里常写简称，
        // 「瘀血阻窍」对不上「瘀血阻滞者」，但「瘀血」对得上。
        // 只保留「只指向一个证型」的词：两个证型都带的词没有指向性，
        // 拿它判归属会把中性条目误判成某个证型的。
        Map<String, String> owner = new LinkedHashMap<>();
        Set<String> shared = new LinkedHashSet<>();
        for (FlowSession.Sx one : kb.syndromes(baseId)) {
            for (String w : careWords(one.getName())) {
                String old = owner.get(w);
                if (old != null && !old.equals(one.getName())) {
                    shared.add(w);
                } else {
                    owner.put(w, one.getName());
                }
            }
        }
        shared.forEach(owner::remove);
        // 长词先比：「风寒感冒」比「风寒」更精确，先命中长的才不会归错
        List<Map.Entry<String, String>> words = new ArrayList<>(owner.entrySet());
        words.sort((a, b) -> Integer.compare(b.getKey().length(), a.getKey().length()));

        String disease = "";
        try {
            String bn = kb.base(baseId) == null ? null : kb.base(baseId).getName();
            disease = StringUtils.hasText(bn) ? bn : "";
        } catch (Exception ignore) {
            // 取不到病名就只按证型词判，大类那一步跳过
        }

        String mine = careKey(syndromeName);
        List<String> mineItems = new ArrayList<>();
        List<String> plain = new ArrayList<>();
        List<String> others = new ArrayList<>();
        for (String item : all) {
            String who = null;
            for (Map.Entry<String, String> e : words) {
                if (item.contains(e.getKey())) {
                    who = e.getValue();
                    break;
                }
            }
            if (who == null) {
                // 教材里有一部分调护是写给「大类」的（「外感头痛多因外邪侵袭所致」），
                // 大类不是证型名，上面的词表永远匹配不上，会当成中性条目排到最前面，
                // 于是血虚头痛的患者读到一段讲外感头痛的话。
                Boolean sup = careSuperMatch(item, disease, syndromeName);
                if (Boolean.FALSE.equals(sup)) {
                    others.add(item);
                    continue;
                }
                if (Boolean.TRUE.equals(sup)) {
                    mineItems.add(item);
                    continue;
                }
                plain.add(item);
            } else if (careKey(who).equals(mine)) {
                mineItems.add(item);
            } else {
                others.add(item);
            }
        }
        List<String> ordered = new ArrayList<>(mineItems);
        ordered.addAll(plain);
        if (!others.isEmpty()) {
            // 一条都不剩就说明过滤太狠（小病可能只有两三条调护），宁可留着也不给空列表
            if (ordered.isEmpty()) {
                s.getTrace().add("调护：" + others.size() + " 条点名的都不是本证型，"
                        + "但筛完一条不剩，退回原文全部保留");
                ordered.addAll(others);
            } else {
                s.getTrace().add("调护：滤掉 " + others.size() + " 条给别的证型写的，不显示 —— "
                        + clipTag(others));
            }
        }
        return trimItems(ordered, limit);
    }

    /**
     * 教材常用的大类调护词 → 归在这大类下的证型名里通常带的字。
     * 头痛 / 咳嗽 / 发热都是先分「外感」「内伤」再分证型，写给大类的条目
     * （「外感头痛多因外邪侵袭所致」）不是哪个具体证型的，得靠这张表判归属。
     */
    private static final String[][] CARE_SUPER = {
            {"外感", "风|寒|暑|湿|燥|火|热|表"},
            {"内伤", "虚|肝|脾|肾|痰|瘀|气|血|阴|阳"},
    };

    /**
     * 条目点的是「大类」而不是某个证型时，当前证型在不在这个大类里。
     *
     * @return null = 这条没提大类；true = 提到了且本证型属于它；false = 提到了但本证型不属它
     */
    private Boolean careSuperMatch(String item, String disease, String syndromeName) {
        if (!StringUtils.hasText(disease)) {
            return null;
        }
        String key = careKey(syndromeName);
        Boolean mine = null;
        for (String[] one : CARE_SUPER) {
            // 「外感头痛」「内伤咳嗽」是分类写法；「避免内伤七情」不是，
            // 所以要求大类词后面紧跟本病名，宁可漏判也不误删中性条目。
            if (!item.contains(one[0] + disease)) {
                continue;
            }
            boolean in = java.util.regex.Pattern.compile(one[1]).matcher(key).find();
            if (in) {
                mine = Boolean.TRUE;
            } else if (mine == null) {
                mine = Boolean.FALSE;
            }
        }
        return mine;
    }

    /** 溯源里点名被滤掉的条目，只取开头几个字，不然一行能占半屏 */
    private String clipTag(List<String> items) {
        List<String> tags = new ArrayList<>();
        for (String it : items) {
            String t = it.length() > 12 ? it.substring(0, 12) + "…" : it;
            tags.add("「" + t + "」");
        }
        return String.join("、", tags);
    }

    /** 证型名 → 识别用核心词（去序号、去「证」「型」） */
    private String careKey(String name) {
        if (!StringUtils.hasText(name)) {
            return "";
        }
        String k = name.trim().replaceAll("^\\d+\\s*[\\.、．]\\s*", "");
        k = k.replaceAll("[证型]$", "");
        return k.trim();
    }

    private List<String> careWords(String name) {
        String k = careKey(name);
        List<String> out = new ArrayList<>();
        if (k.length() < 2) {
            return out;
        }
        out.add(k);
        if (k.length() > 3) {
            out.add(k.substring(0, 3));
        }
        if (k.length() > 2) {
            out.add(k.substring(0, 2));
        }
        return out.stream().distinct().toList();
    }

    private String render(FlowSession.Result r) {
        StringBuilder sb = new StringBuilder();
        String name = StringUtils.hasText(r.getPatientName()) ? r.getPatientName() : r.getSyndrome();
        sb.append("您这个情况，最符合「").append(name).append("」。\n\n");

        if (!r.getEvidences().isEmpty()) {
            sb.append("判断依据是您说的");
            sb.append(r.getEvidences().size() >= 2 ? "这几点：" : "这一点：");
            sb.append(String.join("、", r.getEvidences()));
            if (r.getEvidences().size() >= 2) {
                sb.append("。这几点对应").append(name).append("的典型表现。\n\n");
            } else {
                sb.append("。目前能确定的还不多，上面的说法是个倾向。\n\n");
            }
        }

        // 两个证型的表现都认了：不硬判，但也不装作只剩一个。说清「同时也有」，
        // 让患者知道这不是漏判，是需要医生面诊分轻重。
        if (StringUtils.hasText(r.getSecondary())) {
            sb.append("另外，您说的这些里也有「").append(r.getSecondary())
                    .append("」的表现，这两种情况有可能同时存在，主次还要医生面诊才能分。\n\n");
        }

        // 调护条数与条目截断在 conclude 里统一做，这里不再二次 limit，
        // 否则卡片上是 6 条、对话回放里只剩 4 条，两边对不上
        if (!r.getCareItems().isEmpty()) {
            sb.append("平时注意：");
            sb.append(String.join("；", r.getCareItems()));
            sb.append("。\n\n");
        }

        if (!r.getWarnings().isEmpty()) {
            sb.append("如果出现以下情况，别再等，尽快找医生：");
            sb.append(String.join("；", r.getWarnings()));
            sb.append("。\n\n");
        }

        sb.append(r.getDisclaimer());
        return sb.toString().trim();
    }

    // ================================================================ 七、兜底

    /**
     * 分不开时的收尾。不硬判，但要让患者知道没白来：
     * 复述已采 + 说明分不开 + 给下一步。
     */
    private void fallback(FlowSession s, String disease, String why) {
        StringBuilder asked = new StringBuilder();
        String first = "";
        for (FlowSession.Turn t : s.getTurns()) {
            if ("patient".equals(t.getRole())) {
                if (first.isEmpty()) {
                    first = t.getText();
                }
                asked.append(t.getText()).append("；");
            }
        }
        String reply;
        try {
            reply = askModel(s, "兜底话术（分不清时怎么跟患者交代）",
                    FlowPrompt.fallback(disease, asked.toString(), first),
                    new BigDecimal("0.3"), 400).trim();
            markLast(s, reply.isEmpty() ? "模型回了空话术，用本地兜底文案" : "");
        } catch (Exception e) {
            log.warn("兜底话术调用失败：{}", e.getMessage());
            reply = "";
        }
        if (!StringUtils.hasText(reply)) {
            reply = "您说的这些，和常见的几种情况都比较接近，单凭现有的描述还分不太清。"
                    + "方便的话再补充一点细节，或者直接找医生面诊会更稳妥。";
        }
        s.setStage(STAGE_FALLBACK);
        s.setAsk(null);
        s.getTrace().add("止损收尾：" + why);
        s.getTurns().add(new FlowSession.Turn("doctor", reply));
    }

    private boolean bumpUnknown(FlowSession s) {
        // 「说不好」不排除任何候选，但连续两次就问不出东西了，该停
        int unknown = 0;
        for (FlowSession.Turn t : s.getTurns()) {
            if ("patient".equals(t.getRole()) && "说不好".equals(t.getText())) {
                unknown++;
            }
        }
        return unknown >= MAX_UNKNOWN;
    }

    private String diseaseName(FlowSession s) {
        if (s.getDiseasePool().isEmpty()) {
            return null;
        }
        return s.getDiseasePool().values().iterator().next();
    }

    private String historyText(FlowSession s) {
        if (s.getHistory().isEmpty()) {
            return "（无）";
        }
        StringBuilder sb = new StringBuilder();
        for (Map<String, String> m : s.getHistory()) {
            sb.append("user".equals(m.get("role")) ? "患者：" : "系统：")
                    .append(m.get("content")).append('\n');
        }
        return sb.toString();
    }

    // ================================================================ 工具

    private String optionText(FlowSession.Ask ask, String pickKey) {
        if (ask == null || pickKey == null) {
            return "";
        }
        for (FlowSession.Option o : ask.getOptions()) {
            if (o.getKey().equals(pickKey)) {
                return o.getText();
            }
        }
        return "";
    }

    /** 勾中的几条选项合成一句，记进 turns / history 给后台回放看 */
    private String optionTexts(FlowSession.Ask ask, List<String> keys) {
        if (ask == null || keys == null || keys.isEmpty()) {
            return "";
        }
        List<String> out = new ArrayList<>();
        for (String k : keys) {
            String t = optionText(ask, k);
            if (StringUtils.hasText(t)) {
                out.add(t);
            }
        }
        return String.join("、", out);
    }

    private FlowSession.Option findOption(FlowSession.Ask ask, String pickKey) {
        if (ask == null) {
            return null;
        }
        for (FlowSession.Option o : ask.getOptions()) {
            if (o.getKey().equals(pickKey)) {
                return o;
            }
        }
        return null;
    }

    private List<Map<String, String>> symptomVocab() {
        LambdaQueryWrapper<Symptom> q = new LambdaQueryWrapper<>();
        q.eq(Symptom::getStatus, 1).orderByAsc(Symptom::getCode);
        List<Symptom> rows = symptomMapper.selectList(q);
        List<Map<String, String>> out = new ArrayList<>();
        for (Symptom row : rows) {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("code", row.getCode());
            m.put("name", row.getName());
            m.put("oral", row.getOral() == null ? "" : row.getOral());
            out.add(m);
        }
        return out;
    }

    private JsonNode parse(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return json.readTree(s.substring(start, end + 1));
        } catch (Exception e) {
            log.warn("模型返回的不是合法 JSON：{}", s.length() > 200 ? s.substring(0, 200) : s);
            return null;
        }
    }

    /** 比对前去掉所有空白：教材原文的分行、全角空格不该影响引用校验 */
    private String normalize(String s) {
        return s == null ? "" : s.replaceAll("[\\s\\u3000]+", "");
    }

    private Integer parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return -1;
        }
    }

    /** 供前端展示的症状词表规模，调试页要看 */
    public int symptomCount() {
        return symptomVocab().size();
    }

    public int diseaseCount() {
        return kb.bases().size();
    }

    /** 调试用：当前参与意图判定的清单，后台改完意图能立刻看到效果 */
    public List<Map<String, String>> intents() {
        return enabledIntents();
    }
}
