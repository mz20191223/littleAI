package com.aiinquiry.flow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
public class FlowStartRequest {

    @Schema(description = "患者第一句话", example = "我流鼻涕了")
    private String text;

    @Schema(description = "就诊人 ID，可空")
    private Long memberId;
}
