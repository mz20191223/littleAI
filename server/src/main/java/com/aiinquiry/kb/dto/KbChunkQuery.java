package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 切片列表的筛选条件。
 *
 * <p>单独建对象是因为条件已经十四个，再往上加参数列表就没法读了；
 * Spring 会把 query string 直接绑到这些字段上，前端传什么名字这里就叫什么。
 *
 * <p><b>人员和时间都是「维度 + 值」两段式</b>，一次只看一个维度：
 * 筛人时先说是「上传人 / 审核人 / 入库人 / 更新人」里的哪个，再给名字；
 * 筛时间同理。想四维交叉（上传人=张三 且 审核人=李四）做不到 —— 那种需求
 * 一周出现不了一次，为此把筛选栏铺成八行不值得。
 */
@Data
public class KbChunkQuery {

    @Schema(description = "关键词，匹配切片正文和标题")
    private String keyword;

    @Schema(description = "分类ID；0 = 未分类")
    private Integer categoryId;

    @Schema(description = "1 启用 / 0 停用")
    private Integer status;

    @Schema(description = "0 待审核 / 1 通过 / 2 驳回")
    private Integer auditStatus;

    @Schema(description = "0 未入库 / 1 已入库 / 2 入库失败")
    private Integer embedStatus;

    @Schema(description = "只看某篇文档切出来的")
    private Long docId;

    @Schema(description = "只看某个知识库（疾病）的切片")
    private Long baseId;

    /**
     * 按谁筛：uploader 上传人 / audit 审核人 / embed 入库人 / update 更新人。
     * 空或 unknown = 四个人都匹配 —— 「这个人跟这条切片有没有关系」，
     * 比「他是不是上传人」更接近实际查人的意图。
     */
    @Schema(description = "人员维度：uploader / audit / embed / update；空 = 四个都匹配")
    private String personField;

    @Schema(description = "人员显示名，与 personField 搭配")
    private String person;

    @Schema(description = "时间维度：created / audit / embed / update；空 = created")
    private String timeField;

    @Schema(description = "起始日期 yyyy-MM-dd")
    private String dateFrom;

    @Schema(description = "截止日期 yyyy-MM-dd，含当天")
    private String dateTo;

    private Integer page;

    private Integer size;
}
