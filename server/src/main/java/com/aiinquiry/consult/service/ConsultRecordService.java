package com.aiinquiry.consult.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.common.PageVO;
import com.aiinquiry.consult.dto.RecordDetailVO;
import com.aiinquiry.consult.dto.RecordVO;
import com.aiinquiry.consult.entity.ConsultRecord;
import com.aiinquiry.consult.mapper.ConsultRecordMapper;
import com.aiinquiry.flow.FlowSession;
import com.aiinquiry.flow.dto.FlowVO;
import com.aiinquiry.patient.entity.PatientMember;
import com.aiinquiry.patient.mapper.PatientMemberMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 问诊记录落库。
 *
 * <p>两条设计上的取舍：
 * ① **每屏结束整体覆盖一次**，不是攒到最后一次写。患者问到一半关掉页面，
 * 这次记录也得留下 —— 只写「已完成」的会话，正在问的一定是最多人想看的。
 * ② **落库失败不许影响问诊**。写库只是留痕，患者正在答题，
 * 不能因为一次 insert 超时把他整屏回答丢掉，所以全部 try-catch 兜住，失败只打日志。
 *
 * <p>和新流程的关系：会话状态活在 {@link FlowSession}（内存），这里只负责
 * 落一份给人看的副本 —— 后台列表要看的「谁、什么时候、第一句说什么、判了什么」，
 * 以及详情页要回放的对话。判断过程不落库，落的是结果和留痕。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConsultRecordService {

    /** 三种状态，后台列表按它筛 */
    public static final String RUNNING = "进行中";
    public static final String FINISHED = "已完成";
    public static final String DROPPED = "患者重来";

    private final ConsultRecordMapper mapper;

    private final PatientMemberMapper memberMapper;

    private final ObjectMapper json;

    // ---------------------------------------------------------------- 写入

    /**
     * 把会话的当前状态存一份。按 session_id 覆盖，没有就新建。
     *
     * <p>vo 传进来是为了拿链路留痕（那串句子是在出参组装时才拼好的），
     * 不从会话里再算一遍，免得两处拼法不一致。
     */
    public void save(FlowSession s, FlowVO vo) {
        try {
            ConsultRecord r = mapper.selectOne(new LambdaQueryWrapper<ConsultRecord>()
                    .eq(ConsultRecord::getSessionId, s.getId()));
            boolean insert = r == null;
            if (insert) {
                r = new ConsultRecord();
                r.setSessionId(s.getId());
            }
            // 患者点过「重来」的那次，不能被后续意外的写入改回「进行中」
            if (!DROPPED.equals(r.getStatus())) {
                r.setStatus(s.getResult() != null ? FINISHED : RUNNING);
            }
            fill(r, s, vo);
            if (insert) {
                r.setCreatedAt(LocalDateTime.now());
                mapper.insert(r);
            } else {
                mapper.updateById(r);
            }
        } catch (Exception e) {
            log.warn("问诊记录落库失败，会话 {}：{}", s.getId(), e.getMessage());
        }
    }

    /** 患者点了「重来」：记录不能跟着会话一起消失，标一下原因 */
    public void markDropped(String sessionId, Integer userId) {
        try {
            ConsultRecord r = mapper.selectOne(new LambdaQueryWrapper<ConsultRecord>()
                    .eq(ConsultRecord::getSessionId, sessionId));
            // 会话已经不在内存里时，这里是唯一能校验归属的地方：
            // 不然重启之后谁都能拿别人的会话号把那条记录标成「患者重来」
            if (r == null || (r.getUserId() != null && !Objects.equals(r.getUserId(), userId))) {
                return;
            }
            r.setStatus(DROPPED);
            if (!StringUtils.hasText(r.getStopReason())) {
                r.setStopReason("患者主动重新开始");
            }
            mapper.updateById(r);
        } catch (Exception e) {
            log.warn("标记放弃失败，会话 {}：{}", sessionId, e.getMessage());
        }
    }

    private void fill(ConsultRecord r, FlowSession s, FlowVO vo) {
        r.setUserId(s.getUserId());
        r.setMemberId(s.getMemberId() == null ? null : s.getMemberId().intValue());
        // 姓名与关系是当时的快照：档案以后改名、删人，记录里也要看得出当时给谁看
        if (s.getMemberId() != null) {
            PatientMember m = memberMapper.selectById(s.getMemberId().intValue());
            if (m != null) {
                r.setMemberName(blankToNull(m.getName()));
                r.setMemberRelation(blankToNull(m.getRelation()));
            }
        }
        r.setChiefText(blankToNull(firstPatientText(s)));
        r.setChiefSymptom(blankToNull(chiefSymptomName(s)));
        r.setRounds(s.getRounds());
        r.setDone(s.getResult() != null ? 1 : 0);

        FlowSession.Result res = s.getResult();
        r.setStopReason(blankToNull(stopReason(s)));
        if (res != null) {
            // 列表上显示患者向名称：切片名前面的序号对客服也是噪声
            r.setSyndromeName(blankToNull(
                    StringUtils.hasText(res.getPatientName()) ? res.getPatientName() : res.getSyndrome()));
            // 新流程不设档位，这一列留给旧记录兼容，新记录不填
            r.setCertainty(null);
            r.setDepartment(null);
            r.setResultJson(toJson(res));
        }
        r.setBubblesJson(toJson(s.getTurns()));
        r.setTracesJson(toJson(vo == null ? List.of() : vo.getTrace()));
        // 模型往来：空表不存 "[]"，省得每行都有个没内容的字段
        r.setLlmJson(s.getLlmCalls().isEmpty() ? null : toJson(s.getLlmCalls()));
        // 召回记录同理：没走过召回（开关关着、或者只判了意图）就留空
        r.setRagJson(s.getRagCalls().isEmpty() ? null : toJson(s.getRagCalls()));
        r.setTokens(sumTokens(s));
        r.setUpdatedAt(LocalDateTime.now());
    }

    /**
     * 本次问诊的 token 合计。
     *
     * <p>只加服务商真报了数的（>=0）。有几次没报就不加那几次，
     * 也绝不用字数估一个补上 —— 估出来的数进了成本表，比空着更容易被当真。
     */
    private int sumTokens(FlowSession s) {
        int sum = 0;
        for (FlowSession.LlmCall c : s.getLlmCalls()) {
            if (c.getTotalTokens() >= 0) {
                sum += c.getTotalTokens();
            }
        }
        return sum;
    }

    /**
     * 为什么停下。
     *
     * <p>新流程只有两种收尾：出了结论（池子收敛到一个证型），
     * 或者走不下去（模型报分不开 / 用尽轮次）—— 后者照样要给患者一段话，
     * 但记录里得写清「这不是结论」，不然客服看到会当成确诊。
     */
    private String stopReason(FlowSession s) {
        if (s.getResult() != null) {
            return "证型收敛";
        }
        if (s.getAsk() != null && s.getAsk().isUnclear()) {
            return "分不开，如实告知";
        }
        return null;
    }

    /**
     * 今天这个账号开了几次问诊。
     *
     * <p>按「会话行数」算，不按轮数：限次是为了守住大模型额度，口径越简单越好解释。
     */
    public long countToday(Integer userId) {
        if (userId == null) {
            return 0;
        }
        return mapper.selectCount(new LambdaQueryWrapper<ConsultRecord>()
                .eq(ConsultRecord::getUserId, userId)
                .ge(ConsultRecord::getCreatedAt, LocalDate.now().atStartOfDay()));
    }

    // ---------------------------------------------------------------- 查询

    public PageVO<RecordVO> list(String keyword, String status, String certainty,
                                Integer page, Integer size) {
        LambdaQueryWrapper<ConsultRecord> q = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            q.and(w -> w.like(ConsultRecord::getMemberName, kw)
                    .or().like(ConsultRecord::getChiefText, kw)
                    .or().like(ConsultRecord::getChiefSymptom, kw)
                    .or().like(ConsultRecord::getSyndromeName, kw));
        }
        if (StringUtils.hasText(status)) {
            q.eq(ConsultRecord::getStatus, status.trim());
        }
        if (StringUtils.hasText(certainty)) {
            q.eq(ConsultRecord::getCertainty, certainty.trim());
        }
        // 新的排前面：客服回溯都是找「刚才那通」
        q.orderByDesc(ConsultRecord::getCreatedAt).orderByDesc(ConsultRecord::getId);

        long total;
        List<ConsultRecord> rows;
        if (size != null && size > 0) {
            total = mapper.selectCount(q);
            rows = total == 0 ? List.of() : mapper.selectList(q.last(PageVO.limit(page, size)));
        } else {
            rows = mapper.selectList(q);
            total = rows.size();
        }
        List<RecordVO> out = new ArrayList<>(rows.size());
        for (ConsultRecord r : rows) {
            out.add(toVO(r));
        }
        return PageVO.of(total, out);
    }

    /**
     * 患者端「我的记录」。
     *
     * <p>和上面那个 list() 不是同一个东西：后台看全库、按关键词筛；这里只认 userId，
     * 而且这个条件必须由服务端无条件加上 —— 让前端传 userId 进来筛，
     * 等于把别人问诊过什么交出去。
     */
    public List<RecordVO> mine(Integer userId, Integer limit) {
        if (userId == null) {
            return List.of();
        }
        int n = limit == null || limit <= 0 ? 30 : Math.min(limit, 100);
        List<ConsultRecord> rows = mapper.selectList(new LambdaQueryWrapper<ConsultRecord>()
                .eq(ConsultRecord::getUserId, userId)
                .orderByDesc(ConsultRecord::getCreatedAt)
                .orderByDesc(ConsultRecord::getId)
                .last("limit " + n));
        List<RecordVO> out = new ArrayList<>(rows.size());
        for (ConsultRecord r : rows) {
            out.add(toVO(r));
        }
        return out;
    }

    public RecordDetailVO detail(Long id) {
        ConsultRecord r = mapper.selectById(id);
        if (r == null) {
            throw BizException.badRequest("这条记录不存在");
        }
        return detailOf(r, true);
    }

    /**
     * 患者端取自己那条记录的详情。
     *
     * <p>和 detail() 的差别有两个：核 userId，且不带模型往来。
     * 前一条不能省 —— 记录号是自增的，不校验就等于把全库问诊记录按编号挨个翻出来；
     * 后一条是体积和分寸：提示词里是整段教材原文，患者看结论就够了，
     * 让他看到系统在拿哪几段书对照，反而容易被当成诊断依据。
     */
    public RecordDetailVO myDetail(Long id, Integer userId) {
        ConsultRecord r = mapper.selectById(id);
        if (r == null || userId == null || !userId.equals(r.getUserId())) {
            throw BizException.badRequest("这条记录不存在");
        }
        return detailOf(r, false);
    }

    private RecordDetailVO detailOf(ConsultRecord r, boolean withLlmCalls) {
        RecordDetailVO vo = new RecordDetailVO();
        copy(r, vo);
        vo.setBubbles(parseList(r.getBubblesJson(), FlowSession.Turn.class));
        vo.setTraces(parseList(r.getTracesJson(), String.class));
        if (StringUtils.hasText(r.getResultJson())) {
            try {
                vo.setResult(json.readValue(r.getResultJson(), FlowSession.Result.class));
            } catch (Exception e) {
                log.warn("结论反序列化失败，记录 {}：{}", r.getId(), e.getMessage());
            }
        }
        if (withLlmCalls) {
            vo.setLlmCalls(parseList(r.getLlmJson(), FlowSession.LlmCall.class));
            vo.setRagCalls(parseList(r.getRagJson(), FlowSession.RagCall.class));
        }
        return vo;
    }

    public void remove(Long id) {
        mapper.deleteById(id);
    }

    // ---------------------------------------------------------------- 转换

    private RecordVO toVO(ConsultRecord r) {
        RecordVO vo = new RecordVO();
        copy(r, vo);
        return vo;
    }

    private void copy(ConsultRecord r, RecordVO vo) {
        vo.setId(r.getId());
        vo.setSessionId(r.getSessionId());
        vo.setUserId(r.getUserId());
        vo.setMemberId(r.getMemberId());
        vo.setMemberName(r.getMemberName());
        vo.setMemberRelation(r.getMemberRelation());
        vo.setChiefText(r.getChiefText());
        vo.setChiefSymptom(r.getChiefSymptom());
        vo.setRounds(r.getRounds());
        vo.setStopReason(r.getStopReason());
        vo.setDone(Integer.valueOf(1).equals(r.getDone()));
        vo.setSyndromeName(r.getSyndromeName());
        vo.setCertainty(r.getCertainty());
        vo.setDepartment(r.getDepartment());
        vo.setStatus(r.getStatus());
        vo.setTraceCount(countTraces(r.getTracesJson()));
        vo.setTokens(r.getTokens());
        vo.setCreatedAt(r.getCreatedAt());
        vo.setUpdatedAt(r.getUpdatedAt());
    }

    /** 列表上标「N 步」，不为这一步把整份链路都解析成对象 */
    private Integer countTraces(String tracesJson) {
        if (!StringUtils.hasText(tracesJson)) {
            return 0;
        }
        try {
            return json.readTree(tracesJson).size();
        } catch (Exception e) {
            return 0;
        }
    }

    private <T> List<T> parseList(String raw, Class<T> clazz) {
        if (!StringUtils.hasText(raw)) {
            return new ArrayList<>();
        }
        try {
            return json.readValue(raw, json.getTypeFactory()
                    .constructCollectionType(List.class, clazz));
        } catch (Exception e) {
            log.warn("对话/链路反序列化失败：{}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private String toJson(Object o) {
        if (o == null) {
            return null;
        }
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            log.warn("序列化失败：{}", e.getMessage());
            return null;
        }
    }

    private String blankToNull(String v) {
        return StringUtils.hasText(v) ? v : null;
    }

    /** 患者第一句：问诊开头那句原话，后台列表靠它一眼认出这次看的是什么 */
    private String firstPatientText(FlowSession s) {
        for (FlowSession.Turn t : s.getTurns()) {
            if ("patient".equals(t.getRole())) {
                return t.getText();
            }
        }
        return "";
    }

    /** 记录落到哪个症状：取认出并落地的第一个 */
    private String chiefSymptomName(FlowSession s) {
        if (s.getPicked().isEmpty()) {
            return "";
        }
        return s.getPicked().get(0).getOrDefault("name", "");
    }
}
