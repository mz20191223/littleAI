package com.aiinquiry.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "修改工作流配置")
public class AgentWorkflowSaveRequest {

    @Schema(description = "循环段最多跑几圈", example = "5")
    private Integer maxRounds;

    @Schema(description = "任务完成口径（业务出口），英文逗号分隔", example = "缺口清零,只余一个候选")
    private String exitConditions;

    @Schema(description = "意图未命中时回给患者的话（患者可见）", maxLength = 300)
    private String fallbackReply;

    @Schema(description = "整段问诊总耗时上限（秒）", example = "120")
    private Integer timeoutSeconds;

    @Schema(description = "连续调用大模型失败几次就中止", example = "3")
    private Integer maxLlmFailures;

    @Schema(description = "1 启用 / 0 停用")
    private Integer status;
}
