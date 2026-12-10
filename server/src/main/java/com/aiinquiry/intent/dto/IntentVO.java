package com.aiinquiry.intent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 意图出参。二级意图带上级名称与完整路径，便于列表里一眼看出挂在哪。
 */
@Data
@Schema(description = "意图出参")
public class IntentVO {

    @Schema(description = "意图 ID（自增）", example = "2")
    private Integer id;

    @Schema(description = "上级意图 ID，一级为 0", example = "1")
    private Integer parentId;

    @Schema(description = "层级：1 一级 / 2 二级", example = "2")
    private Integer level;

    @Schema(description = "意图名称", example = "辨证问诊")
    private String name;

    @Schema(description = "业务编码", example = "INQ_DZ")
    private String code;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "排序号", example = "10")
    private Integer sort;

    @Schema(description = "状态：1 启用 / 0 停用", example = "1")
    private Integer status;

    @Schema(description = "创建时间")
    private LocalDateTime createdAt;

    @Schema(description = "更新时间")
    private LocalDateTime updatedAt;

    @Schema(description = "上级意图名称，一级为空", example = "问诊")
    private String parentName;

    @Schema(description = "完整路径，一级就是名称本身", example = "问诊 / 辨证问诊")
    private String path;

    @Schema(description = "下级意图，仅树形接口返回")
    private List<IntentVO> children;
}
