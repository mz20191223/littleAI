package com.aiinquiry.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
@Schema(description = "步骤试运行结果")
public class AgentPreviewVO {

    @Schema(description = "步骤名称")
    private String stepName;

    @Schema(description = "用的哪个模型")
    private String model;

    @Schema(description = "占位符替换后的完整文本，就是真正发给模型的那段")
    private String rendered;

    @Schema(description = "模型原样回答")
    private String output;

    @Schema(description = "占位符替换明细：占位符 -> 填入的值")
    private Map<String, String> filled;

    @Schema(description = "模型没配好时，这里说明缺什么")
    private List<String> warnings;

    @Schema(description = "耗时毫秒")
    private Long ms;
}
