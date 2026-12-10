package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Schema(description = "知识库（一个疾病一个库）")
public class KbBaseVO {

    private Integer id;

    @Schema(description = "库名，通常就是病名")
    private String name;

    @Schema(description = "对应疾病编码，可空")
    private String diseaseCode;

    @Schema(description = "所属章节")
    private String chapter;

    private String remark;

    @Schema(description = "切片总数")
    private Integer chunkCount;

    @Schema(description = "来源文档数")
    private Integer docCount;

    private Integer sort;

    @Schema(description = "1 启用 / 0 停用")
    private Integer status;

    private LocalDateTime createdAt;
}
