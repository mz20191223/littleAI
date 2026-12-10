package com.aiinquiry.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "新增/修改步骤提示词")
public class AgentPromptSaveRequest {

    @Size(max = 50, message = "提示词名称最长 50 字")
    @Schema(description = "提示词名称", example = "系统提示词")
    private String name;

    @NotBlank(message = "提示词内容不能为空")
    @Schema(description = "提示词内容，支持 {{占位符}}", requiredMode = Schema.RequiredMode.REQUIRED)
    private String content;

    @Schema(description = "同一步骤内的顺序")
    private Integer sort;

    @Schema(description = "1 启用 / 0 停用")
    private Integer status;
}
