package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Schema(description = "知识分类出参")
public class KbCategoryVO {

    private Integer id;

    @Schema(description = "分类名", example = "证型表现")
    private String name;

    @Schema(description = "编码", example = "syndrome_manifestation")
    private String code;

    @Schema(description = "切分正则")
    private String regex;

    private String remark;

    private Integer sort;

    private Integer status;

    @Schema(description = "这个分类下已有多少片")
    private Long chunkCount;

    @Schema(description = "正则是否合法。写错的规则会让整篇退回按分类名匹配，列表上要能看出来")
    private Boolean regexValid;

    private LocalDateTime createdAt;
}
