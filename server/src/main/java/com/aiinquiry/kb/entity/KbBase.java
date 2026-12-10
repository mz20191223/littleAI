package com.aiinquiry.kb.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库：一个疾病一个库（头痛、眩晕…）。
 *
 * <p>为什么单独一层，而不是复用「分类」：这两个维度是正交的。
 * 知识库回答「这段知识治哪个病」，知识类型回答「这段知识是什么用途」。
 * 头痛库里有「证型表现」和「鉴别要点」；「证型表现」这个类型在头痛库、
 * 眩晕库里都有，装的是各自的原文。
 *
 * <p>检索时第一道过滤就是它 —— 不做这一层，第二个病进来就会和第一个病
 * 的切片混在同一个池子里互相污染。
 */
@Data
@TableName("kb_base")
public class KbBase {

    @TableId(type = IdType.AUTO)
    private Integer id;

    /** 库名，通常就是病名；唯一 */
    private String name;

    /** 对应 disease.code，可空 —— 空表示这个库还没挂到疾病表上 */
    private String diseaseCode;

    /** 章节路径，如「第三章 脑系病证」，用于溯源时说明出自哪一章 */
    private String chapter;

    private String remark;

    /** 贡献过切片的不同文档数（冗余统计，列表页少一次 count） */
    private Integer docCount;

    private Integer chunkCount;

    private Integer sort;

    /** 1 启用 / 0 停用；停用后整库检索不到 */
    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
