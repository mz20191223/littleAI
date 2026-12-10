package com.aiinquiry.intent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 意图新增/修改入参。level 不由前端传，由 parentId 推导。
 */
@Data
@Schema(description = "意图新增/修改入参")
public class IntentSaveRequest {

    @Schema(description = "上级意图 ID。0 或不传 = 一级意图；传二级的 ID 会被拒绝（只支持两级）", example = "0")
    private Integer parentId;

    @NotBlank(message = "意图名称不能为空")
    @Size(max = 50, message = "意图名称最长 50 字")
    @Schema(description = "意图名称，同一上级下不能重名，最长 50 字", example = "辨证问诊", requiredMode = Schema.RequiredMode.REQUIRED)
    private String name;

    @Size(max = 50, message = "业务编码最长 50 字")
    @Schema(description = "业务编码，可留空", example = "INQ_DZ")
    private String code;

    @Size(max = 255, message = "备注最长 255 字")
    @Schema(description = "备注，最长 255 字", example = "按证型逐一追问")
    private String remark;

    @Schema(description = "排序号，越小越靠前，不传默认 0", example = "10")
    private Integer sort;

    @Schema(description = "状态：1 启用 / 0 停用，新增不传默认 1", example = "1")
    private Integer status;
}
