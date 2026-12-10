package com.aiinquiry.kb.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识切片：一篇文档被切出来的一段正文。
 *
 * <p>{@code matchHint} 记的是「按哪条规则切到这里的」—— 正则片段原文或者
 * 「分类名兜底」。切歪的时候，这一列是唯一能看出「为什么这一段落到了这个分类」
 * 的东西，删了就只能靠肉眼重切一遍。
 */
@Data
@TableName("kb_chunk")
public class KbChunk {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long docId;

    /**
     * 来源子文档（拆分产物）。
     *
     * <p>为什么不把子文档复制一份到 kb_doc：子文档本身就是一份文档，
     * 复制会产生两份内容，改一处漏一处。所以两个来源各占一列，
     * 同一时刻只会有一列有值。
     */
    private Long splitDocId;

    /** 所属知识库（一个疾病一个库）；空 = 未能分库，只能整库检索时兜底 */
    private Long baseId;

    /** 归属分类；空 = 未分类，检索时不参与分类过滤 */
    private Integer categoryId;

    /** 章节路径，如「第三章/第一节 头痛/外感/风寒外束」；溯源和按路径过滤靠它 */
    private String sectionPath;

    /** 文档标题，列表直接显示，不必回查 doc */
    private String title;

    /** 本文档内第几片，从 1 开始 */
    private Integer chunkNo;

    /** 切法：heading / numbering / paragraph / fixed。重新切时按它复现同一套边界 */
    private String chunkMethod;

    /** 参数，如 `800|100`（单片上限字数 | 相邻重叠字数） */
    private String chunkParam;

    private String content;

    /** 正文字数（去空白） */
    private Integer charCount;

    /**
     * 整片 token 数（含 [CLS]/[SEP]）。
     *
     * <p>比 charCount 更接近模型真正吃进去的量：中文大致 1 字 1 token，
     * 但英文单词、竖线表格各有折算。判断「这片要不要续切」看的是这个，不是字数。
     * 空值表示还没算过 —— 老数据第一次被列表查到时懒回填。
     */
    private Integer tokenCount;

    // ------------------------------------------------------------ 向量化

    /** 0 未向量化 / 1 已向量化 / 2 失败 */
    private Integer embedStatus;

    /** 存进向量库的段数：1 = 整片直接入，>1 = 超过模型窗口，续切成了多段 */
    private Integer embedParts;

    /** 算这条向量用的模型，换模型时据此判断哪些要重算 */
    private String embedModel;

    /** 失败原因，只在 embedStatus=2 时有值 */
    private String embedError;

    private LocalDateTime embeddedAt;

    /**
     * 入库人显示名（快照）。一键入库时同批切片共用一个名字 ——
     * 记的是「谁按了那个按钮」，不是「谁算的向量」。
     */
    private String embedBy;

    private String matchHint;

    private String uploader;

    private Integer uploaderId;

    /** 1 启用 / 0 停用；停用的检索不到 */
    private Integer status;

    /**
     * 0 待审核 / 1 通过 / 2 驳回。
     *
     * <p>和 {@code status} 分开：status 是「算不算数」的运营开关，可以来回拨；
     * 这个是「内容有没有人看过」的准入判断，只在切完和改完时回到 0。
     * 向量化只取「通过 + 启用」的，两个条件缺一不可。
     */
    private Integer auditStatus;

    /** 审核人显示名，存快照：人员改名或离职不影响历史记录 */
    private String auditBy;

    private LocalDateTime auditAt;

    /** 驳回原因；通过时也可以写一句备注 */
    private String auditRemark;

    private LocalDateTime createdAt;

    /**
     * 更新人显示名（快照）。改正文或改分类时记；
     * 审核、启停这类操作有各自的字段，不挤到这里。
     */
    private String updatedBy;

    private LocalDateTime updatedAt;
}
