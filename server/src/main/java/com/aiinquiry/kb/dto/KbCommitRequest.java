package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

@Data
@Schema(description = "提交切片入参")
public class KbCommitRequest {

    @Schema(description = "参与切分的分类 ID。传空 = 用全部启用的分类；只传一个 = 整篇算这个分类",
            example = "[3,4]")
    private List<Integer> categoryIds;

    @Schema(description = "覆盖切片上限（字）。留空用知识库设置里的值")
    private Integer maxChars;
}
