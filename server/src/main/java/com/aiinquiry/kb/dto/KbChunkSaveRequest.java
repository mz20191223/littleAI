package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
@Schema(description = "知识切片编辑入参：只让改内容和归属，改完不重切")
public class KbChunkSaveRequest {

    @Schema(description = "归属分类；传 0 或 null 表示改为未分类")
    private Integer categoryId;

    @NotNull(message = "内容不能为空")
    @Schema(description = "切片正文")
    private String content;

    @Schema(description = "1 启用 / 0 停用")
    private Integer status;
}
