package com.aiinquiry.consult.dto;

import com.aiinquiry.flow.FlowSession;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.ArrayList;
import java.util.List;

/**
 * 问诊记录详情：列表行 + 整段对话 + 链路留痕 + 结论。
 *
 * <p>三样都从库里存的 JSON 反序列化回来。新流程存的对话就是
 * {@link FlowSession.Turn}（谁说的、说了什么），链路是一串给人看的中文句子 ——
 * 不再有「工作流第几步、耗时多少毫秒」那一套，新流程里没有那种节点。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "问诊记录详情")
public class RecordDetailVO extends RecordVO {

    @Schema(description = "整段对话，按时间顺序，回放用")
    private List<FlowSession.Turn> bubbles = new ArrayList<>();

    @Schema(description = "链路留痕，每行一句")
    private List<String> traces = new ArrayList<>();

    /**
     * 模型往来原文：每一步发给模型的提示词、原始返回、耗时、本地校验结论。
     *
     * <p>和 traces 是两层：traces 说「走了哪几步」，这份说「每一步跟模型说了什么」。
     * 只有后台详情接口给；患者端「我的记录」走 myDetail，同样带这个字段 ——
     * 但提示词里是整段教材原文，那边只渲染结论，不在界面上展开。
     */
    @Schema(description = "模型往来，每次调用一条；旧记录为空")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<FlowSession.LlmCall> llmCalls = new ArrayList<>();

    /**
     * 召回记录：每次认症状都留一份「召回池 + 粗排分 + 重排结果」。
     *
     * <p>和 llmCalls 是上下游关系：llmCalls 里那次「认症状」，它的输入就是这里的
     * kept 那几段。结论错的时候先看这里 —— 池子里有没有对的原文，
     * 有的话是重排丢了还是模型没认出来，两种改法完全不同。
     *
     * <p>同样只在后台详情返回：里面有整段教材，患者端连字段都不出现。
     */
    @Schema(description = "召回记录，每次召回一条；旧记录为空")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<FlowSession.RagCall> ragCalls = new ArrayList<>();

    @Schema(description = "结论，未出结论时为空")
    private FlowSession.Result result;
}
