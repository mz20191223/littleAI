package com.aiinquiry.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "步骤试运行入参")
public class AgentPreviewRequest {

    @Schema(description = "测试用的患者原话，会填进 {{患者原话}}", example = "我最近总是失眠，白天浑身没劲")
    private String input;

    @Schema(description = "用哪条提示词；不传就用该步骤第一条启用的")
    private Integer promptId;
}
