package com.aiinquiry.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Schema(description = "修改工作流步骤")
public class AgentStepSaveRequest {

    @Size(max = 50, message = "步骤名称最长 50 字")
    @Schema(description = "步骤名称")
    private String name;

    @Schema(description = "所属段：入口 / 循环 / 收尾")
    private String stage;

    @Schema(description = "类型：模型 / 本地 / 查表 / 规则 / 输出")
    private String stepType;

    @Schema(description = "1 启用 / 0 停用")
    private Integer status;

    @Schema(description = "模型名")
    private String model;

    @Schema(description = "温度 0 ~ 2")
    private BigDecimal temperature;

    @Schema(description = "最大输出长度")
    private Integer maxTokens;

    @Schema(description = "步骤参数，JSON 文本")
    @Size(max = 500, message = "步骤参数最长 500 字")
    private String params;

    @Schema(description = "出错处理：中断 / 降级")
    private String failMode;
}
