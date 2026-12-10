package com.aiinquiry.flow.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.consult.service.ConsultRecordService;
import com.aiinquiry.flow.FlowEngine;
import com.aiinquiry.flow.FlowSession;
import com.aiinquiry.flow.dto.FlowVO;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 会话管理与归属校验。
 *
 * <p>会话本身存内存，不逐屏建表 —— 落库的是「问诊记录」（一次会话一行，
 * 每屏覆盖一次），不是中间态的每一份快照。一屏一写反而会产生大量半截数据。
 *
 * <p>归属：开会话时记下当前账号号。之后每一次往下答都要核一遍 ——
 * 光有会话 ID 不够，会话 ID 会出现在链接、日志、别人的截图里。
 * 后台调试会话（{@code admin=true}）不记归属，也允许管理员看任意会话。
 */
@Service
@RequiredArgsConstructor
public class FlowService {

    private final FlowEngine engine;

    private final ConsultRecordService recordService;

    private final Map<String, FlowSession> sessions = new ConcurrentHashMap<>();

    /** 会话闲置多久算废：患者在诊室里一般不会中途停半小时 */
    private static final long IDLE_MS = 30 * 60 * 1000L;

    /**
     * 开一次问诊。
     *
     * @param admin 后台调试入口传 true：不记患者身份，会话不归属任何人
     */
    public FlowVO start(String text, Integer userId, Long memberId, boolean admin) {
        if (text == null || text.isBlank()) {
            throw BizException.badRequest("请先说说您哪儿不舒服");
        }
        FlowSession s = new FlowSession();
        s.setId(UUID.randomUUID().toString().replace("-", ""));
        s.setUserId(admin ? null : userId);
        s.setMemberId(memberId);
        engine.start(s, text.trim());
        sessions.put(s.getId(), s);
        return snapshot(s, admin);
    }

    public FlowVO answer(String sessionId, String pick, java.util.List<String> picks,
                         String text, Integer userId, boolean admin) {
        FlowSession s = must(sessionId, userId, admin);
        s.setLastActiveAt(System.currentTimeMillis());
        engine.answer(s, pick, picks, text);
        return snapshot(s, admin);
    }

    public FlowVO get(String sessionId, Integer userId, boolean admin) {
        return snapshot(must(sessionId, userId, admin), admin);
    }

    public FlowVO bindMember(String sessionId, Long memberId, Integer userId, boolean admin) {
        FlowSession s = must(sessionId, userId, admin);
        s.setMemberId(memberId);
        return snapshot(s, admin);
    }

    public void drop(String sessionId, Integer userId, boolean admin) {
        FlowSession s = must(sessionId, userId, admin);
        sessions.remove(sessionId);
        // 记录不能跟着会话一起消失：标一下「患者主动重来」，后台才看得出这次为什么没问完
        recordService.markDropped(sessionId, s.getUserId());
    }

    /** 症状词表 / 病库规模，调试页看这个确认数据在不在 */
    public FlowVO.Meta meta() {
        FlowVO.Meta m = new FlowVO.Meta();
        m.setSymptomCount(engine.symptomCount());
        m.setDiseaseCount(engine.diseaseCount());
        return m;
    }

    /** 当前参与判定的意图清单，调试用 */
    public java.util.List<java.util.Map<String, String>> intents() {
        return engine.intents();
    }

    /** 出参组装 + 顺手落一份记录：前端要的那份就是记录要的那份，不重复算两遍 */
    private FlowVO snapshot(FlowSession s, boolean admin) {
        // 模型往来只给调试入口：患者端拿到的提示词里是整段教材原文，没必要也不该给
        FlowVO vo = FlowVO.of(s, admin);
        recordService.save(s, vo);
        return vo;
    }

    /**
     * 取会话并核归属。
     *
     * <p>规则分两种：
     * · 患者会话（userId 有值）—— 只有本人能继续；管理员经调试入口也能看；
     * · 调试会话（userId 为空）—— 只有管理员能继续，患者拿着 ID 也进不来。
     */
    private FlowSession must(String sessionId, Integer userId, boolean admin) {
        FlowSession s = sessions.get(sessionId);
        if (s == null) {
            throw BizException.badRequest("会话不存在或已过期，请重新开始");
        }
        if (admin) {
            return s;
        }
        if (s.getUserId() == null || !Objects.equals(s.getUserId(), userId)) {
            throw BizException.forbidden("这次问诊不属于当前账号，请重新开始");
        }
        return s;
    }

    /** 每十分钟扫一次，清掉闲置会话。不清会一直涨，患者越多涨得越快 */
    @Scheduled(fixedDelay = 10 * 60 * 1000L)
    public void sweep() {
        long now = System.currentTimeMillis();
        sessions.entrySet().removeIf(e -> now - e.getValue().getLastActiveAt() > IDLE_MS);
    }
}
