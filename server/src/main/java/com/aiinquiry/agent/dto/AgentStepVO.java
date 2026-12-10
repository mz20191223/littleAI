package com.aiinquiry.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

@Data
@Schema(description = "工作流步骤")
public class AgentStepVO {

    @Schema(description = "主键")
    private Integer id;

    @Schema(description = "工作流ID")
    private Integer workflowId;

    @Schema(description = "所属段：入口 / 循环 / 收尾", example = "循环")
    private String stage;

    @Schema(description = "步骤名称", example = "症状落地")
    private String name;

    @Schema(description = "类型：模型 / 本地 / 查表 / 规则 / 输出", example = "本地")
    private String stepType;

    private Integer sort;

    @Schema(description = "1 启用 / 0 停用")
    private Integer status;

    @Schema(description = "模型名")
    private String model;

    private BigDecimal temperature;

    private Integer maxTokens;

    @Schema(description = "步骤参数，JSON 文本")
    private String params;

    @Schema(description = "出错处理：中断 / 降级")
    private String failMode;

    @Schema(description = "这一步的提示词里能用的占位符；只能用前面步骤已经产出的")
    private List<String> placeholders;

    @Schema(description = "这一步挂的提示词")
    private List<AgentPromptVO> prompts;
}
