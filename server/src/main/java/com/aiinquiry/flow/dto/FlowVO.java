package com.aiinquiry.flow.dto;

import com.aiinquiry.flow.FlowSession;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 一屏的完整快照。前端拿到它就直接重建整个对话，不做增量合并。
 */
@Data
public class FlowVO {

    private String sessionId;

    private String stage;

    private String intentCode;

    private List<FlowSession.Turn> turns = new ArrayList<>();

    private FlowSession.Ask ask;

    private FlowSession.Result result;

    private int rounds;

    // ------------------------------------------------------------ 调试用
    // 患者端不显示这几项，但排查「为什么问这一句 / 为什么排除那个」全靠它

    private List<String> picked = new ArrayList<>();

    private List<String> diseasePool = new ArrayList<>();

    private List<String> syndromePool = new ArrayList<>();

    private List<String> trace = new ArrayList<>();

    /**
     * 模型往来：每一次调模型，发出去的提示词和拿回来的原文。
     *
     * <p>只在后台调试入口填。患者端不返回 —— 提示词里是整段教材原文和候选证型切片，
     * 一是体积，二是没必要让患者看见系统在拿哪几段书对照，容易当成诊断依据。
     *
     * <p>NON_EMPTY：患者端这条链不填，就整个字段不出现，而不是给个空数组。
     * 空数组也算「有这个口子」，抓包看见会好奇里面本来该有什么。
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<FlowSession.LlmCall> llmCalls = new ArrayList<>();

    /**
     * 召回记录：每次从资料库找依据，召回池和重排结果整份。和 llmCalls 一起，只在调试入口填。
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<FlowSession.RagCall> ragCalls = new ArrayList<>();

    /** 本次会话累计 token，调试页顶部显示一个总数 */
    private int tokens;

    public static FlowVO of(FlowSession s) {
        return of(s, false);
    }

    /**
     * @param withLlmCalls 后台调试页传 true：多带一份模型往来。
     *                     患者端那条链一律 false，不是「前端不显示」而是压根不发。
     */
    public static FlowVO of(FlowSession s, boolean withLlmCalls) {
        FlowVO vo = new FlowVO();
        vo.setSessionId(s.getId());
        vo.setStage(s.getStage());
        vo.setIntentCode(s.getIntentCode());
        vo.setTurns(s.getTurns());
        vo.setAsk(s.getAsk());
        vo.setResult(s.getResult());
        vo.setRounds(s.getRounds());

        s.getPicked().forEach(p -> vo.getPicked().add(p.get("name")));
        s.getDiseasePool().forEach((id, name) -> vo.getDiseasePool().add(id + " " + name));
        s.getSyndromePool().forEach(sx -> vo.getSyndromePool().add(sx.getChunkId() + " " + sx.getName()));

        // 链路留痕由引擎在每个节点当场写下（含本次这一屏刚发生的事）。
        // 不在这里二次拼装 —— 两处拼出来的话，患者端看到的和落库的对不上。
        vo.setTrace(new ArrayList<>(s.getTrace()));

        if (withLlmCalls) {
            vo.setLlmCalls(new ArrayList<>(s.getLlmCalls()));
            vo.setRagCalls(new ArrayList<>(s.getRagCalls()));
            vo.setTokens(s.getLlmCalls().stream().mapToInt(c -> Math.max(c.getTotalTokens(), 0)).sum());
        }
        return vo;
    }

    /** 调试页用的数据规模：词表几条、病库几个 */
    @Data
    public static class Meta {
        private int symptomCount;
        private int diseaseCount;
    }
}
