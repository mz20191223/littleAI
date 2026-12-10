package com.aiinquiry.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "步骤提示词")
public class AgentPromptVO {

    @Schema(description = "主键")
    private Integer id;

    @Schema(description = "步骤ID")
    private Integer stepId;

    @Schema(description = "提示词名称", example = "系统提示词")
    private String name;

    @Schema(description = "提示词内容")
    private String content;

    private Integer sort;

    @Schema(description = "1 启用 / 0 停用")
    private Integer status;
}
