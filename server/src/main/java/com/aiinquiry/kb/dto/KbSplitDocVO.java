package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Schema(description = "拆分出来的子文档")
public class KbSplitDocVO {

    private Long id;

    private Long jobId;

    private Integer seq;

    private String title;

    @Schema(description = "原始主标题，改过名才和 title 不同")
    private String originTitle;

    @Schema(description = "标题路径")
    private String path;

    private Integer level;

    private Integer charCount;

    @Schema(description = "下面还有几个子标题")
    private Integer childCount;

    private String preview;

    @Schema(description = "0 候选 / 1 已解析待切分 / 2 已切分待审核 / 3 已切分已审核")
    private Integer status;

    @Schema(description = "状态中文，前端直接显示，避免两边各写一套")
    private String statusText;

    private Integer chunkCount;

    @Schema(description = "切法：heading / numbering / paragraph / fixed；空 = 还没切")
    private String chunkMethod;

    @Schema(description = "归属知识库 id")
    private Integer baseId;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
