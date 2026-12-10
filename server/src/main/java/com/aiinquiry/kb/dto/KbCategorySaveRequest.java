package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "知识分类新增/编辑入参")
public class KbCategorySaveRequest {

    @NotBlank(message = "分类名不能为空")
    @Size(max = 64, message = "分类名最长 64 字")
    @Schema(description = "分类名", example = "证型表现")
    private String name;

    @Size(max = 32, message = "编码最长 32 字")
    @Schema(description = "编码；留空则自动生成", example = "syndrome_manifestation")
    private String code;

    @Size(max = 500, message = "正则最长 500 字")
    @Schema(description = "切分正则。命中位置作为本分类内容的起点；留空则用分类名做字面匹配",
            example = "^【?证型表现】?|^\\d+[\\.、]\\s*\\S+证")
    private String regex;

    @Size(max = 255)
    @Schema(description = "备注：这个分类装什么、给谁用")
    private String remark;

    @Schema(description = "排序，数字越小越靠前", example = "30")
    private Integer sort;

    @Schema(description = "1 启用 / 0 停用", example = "1")
    private Integer status;
}
