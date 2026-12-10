package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

@Data
@Schema(description = "确认拆分入参：按顺序给出要保留的子文档")
public class KbSplitConfirmRequest {

    @Schema(description = "保留哪些、叫什么名字、先后顺序。没传的候选会被删掉")
    private List<Item> docs;

    @Data
    @Schema(description = "一份子文档")
    public static class Item {

        @Schema(description = "候选 ID")
        private Long id;

        @Schema(description = "子文档名；不传或空则用原主标题")
        private String title;
    }
}
