package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Schema(description = "知识文档出参")
public class KbDocVO {

    private Long id;

    private String title;

    private String fileName;

    private String fileExt;

    private Long fileSize;

    @Schema(description = "解析出的正文字数")
    private Integer charCount;

    @Schema(description = "切出多少片")
    private Integer chunkCount;

    @Schema(description = "勾选的分类名，逗号分隔")
    private String categoryNames;

    @Schema(description = "0 待切 / 1 已切 / 2 失败")
    private Integer status;

    private String failReason;

    private String uploader;

    private LocalDateTime createdAt;
}
