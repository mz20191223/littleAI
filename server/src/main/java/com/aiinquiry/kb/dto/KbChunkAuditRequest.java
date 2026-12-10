package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 切片审核请求。
 *
 * <p>一个类同时给三个接口用：单条、批量、按范围一键。字段大多可空，
 * 因为「审哪几条」由接口决定，这里只承载「审成什么」和「为什么」。
 */
@Data
@Schema(description = "切片审核入参")
public class KbChunkAuditRequest {

    @Schema(description = "要审的切片 ID；单条审核走路径参数，这里用于批量")
    private List<Long> ids;

    @Schema(description = "1 通过 / 2 驳回；不传默认通过")
    private Integer auditStatus;

    @Schema(description = "驳回原因或审核备注；驳回时建议写，不写前端也会生成一句默认原因")
    private String remark;

    @Schema(description = "一键审核范围：只审这篇文档切出来的切片")
    private Long docId;

    @Schema(description = "一键审核范围：只审这个知识库（疾病）的切片")
    private Long baseId;

    @Schema(description = "一键审核范围：只审这个分类的切片")
    private Integer categoryId;
}
