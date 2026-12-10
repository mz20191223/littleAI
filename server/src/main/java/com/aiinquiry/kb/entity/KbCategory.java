package com.aiinquiry.kb.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识分类：教材里的一「类」内容，如「证型表现」「鉴别要点」。
 *
 * <p>{@code regex} 是这个分类的识别规则。为什么要它：一份教材从头到尾是连续的，
 * 同一个文件里既有证型表现也有调护预防，上传的人只知道自己传的是「头痛那一章」，
 * 不知道第几行换类。所以让分类自己声明「我从哪一行开始」，切片时把全文按这些
 * 位置断开，各归各类 —— 一段文本里涵盖多个分类时就是靠这个切的。
 *
 * <p>没填正则的分类，退化成用分类名做字面匹配。一个字段两用，不另设开关。
 */
@Data
@TableName("kb_category")
public class KbCategory {

    @TableId(type = IdType.AUTO)
    private Integer id;

    /** 分类名，如「证型表现」 */
    private String name;

    /** 编码，如 syndrome_manifestation。检索侧按它过滤，建好别再改 */
    private String code;

    /** 切分正则；<b>已废弃</b>。它绑死某一本书的排版体例，换教材即静默失效，切分改由文档标题层级决定。
     *  字段保留只为兼容旧数据，新逻辑不再读它 */
    private String regex;

    /**
     * 1 = 产品内置，0 = 客户自建。
     *
     * <p>内置那几类（证型表现 / 鉴别要点 / 调护预防 / 危险信号 / 科室归属 / 诊断内容 / 疾病概述）
     * 的 {@code code} 会被引擎按名取用，所以不可删、code 不可改。
     * 客户自建的知识类型（方剂组成、针灸取穴、医案…）没有代码按 name 取，
     * 随便增删都不影响任何环节。
     */
    private Integer builtin;

    /** 空 = 全局可用（内置的都是空）；有值 = 只属于某个知识库 */
    private Integer baseId;

    /** 这个分类装什么、给谁用 */
    private String remark;

    private Integer sort;

    /** 1 启用 / 0 停用 */
    private Integer status;

    /**
     * 1 = 参与向量检索；0 = 只给引擎读，不入向量库。
     *
     * <p>为什么单开一列：切片能被告引擎读到，前提是 {@code audit_status=1}，
     * 而 {@code audit_status=1} 恰好也是「该进向量库」的开关。部位词表这类
     * 纯配置内容需要「能读但不被检索」，两个诉求绑在同一个字段上做不到，
     * 所以把「算不算知识」和「要不要被搜到」拆开。
     */
    private Integer indexed;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
