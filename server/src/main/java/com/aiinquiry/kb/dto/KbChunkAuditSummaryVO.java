package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 审核进度计数。前端顶部几个标签页的数字就取这里。
 *
 * <p>单独出一个接口而不是让页面自己统计：切片数是分页的，前端手上只有当页 20 条，
 * 自己数出来的「待审核 3」和真实的「待审核 231」差了两位数量级。
 */
@Data
@Schema(description = "切片审核进度")
public class KbChunkAuditSummaryVO {

    @Schema(description = "待审核")
    private long pending;

    @Schema(description = "已通过")
    private long passed;

    @Schema(description = "已驳回")
    private long rejected;

    @Schema(description = "合计（不受审核状态过滤影响）")
    private long total;

    /**
     * 已通过 + 启用 + 还没进向量库的条数。「一键入库」的可点性就靠它。
     *
     * <p>为什么放在这里而不是取 /api/rag/status：那个接口要连向量库，
     * 向量库一断，连「有多少条待入库」都问不到，按钮就莫名变灰。
     * 而这个数是数据库里的事实，查库就得，跟向量库通不通没关系。
     */
    @Schema(description = "已通过但还没入库的条数")
    private long unembedded;
}
