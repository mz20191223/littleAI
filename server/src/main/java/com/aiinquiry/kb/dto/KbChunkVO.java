package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Schema(description = "知识切片出参")
public class KbChunkVO {

    private Long id;

    private Long docId;

    @Schema(description = "所属知识库；空=未分库")
    private Long baseId;

    @Schema(description = "所属知识库名，如「头痛」")
    private String baseName;

    @Schema(description = "章节路径，如「第三章/第一节 头痛/外感/风寒外束」")
    private String sectionPath;

    private Integer categoryId;

    @Schema(description = "分类名，未分类时为空")
    private String categoryName;

    @Schema(description = "文档标题")
    private String title;

    @Schema(description = "本文档内第几片")
    private Integer chunkNo;

    @Schema(description = "切片正文")
    private String content;

    @Schema(description = "正文字数（去空白）")
    private Integer charCount;

    @Schema(description = "整片 token 数（含 CLS/SEP）；判断要不要续切看它，不看字数")
    private Integer tokenCount;

    @Schema(description = "tokenCount 是估算值（分词器没就绪时才会为 true，界面显示 ≈）")
    private Boolean tokenEstimated;

    @Schema(description = "模型的 token 上限；tokenCount 超过它就要续切")
    private Integer maxTokens;

    @Schema(description = "0 未向量化 / 1 已向量化 / 2 失败")
    private Integer embedStatus;

    @Schema(description = "存进向量库的段数；>1 表示续切过")
    private Integer embedParts;

    @Schema(description = "向量化失败原因")
    private String embedError;

    @Schema(description = "最近一次写入向量库的时间")
    private LocalDateTime embeddedAt;

    @Schema(description = "入库人")
    private String embedBy;

    @Schema(description = "按哪条规则切到这里的")
    private String matchHint;

    @Schema(description = "上传人")
    private String uploader;

    @Schema(description = "1 启用 / 0 停用")
    private Integer status;

    @Schema(description = "0 待审核 / 1 通过 / 2 驳回")
    private Integer auditStatus;

    @Schema(description = "审核人")
    private String auditBy;

    @Schema(description = "审核时间")
    private LocalDateTime auditAt;

    @Schema(description = "驳回原因或审核备注")
    private String auditRemark;

    @Schema(description = "上传时间")
    private LocalDateTime createdAt;

    @Schema(description = "更新人")
    private String updatedBy;

    @Schema(description = "更新时间")
    private LocalDateTime updatedAt;
}
