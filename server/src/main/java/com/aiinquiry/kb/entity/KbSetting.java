package com.aiinquiry.kb.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库设置（只有一行，id=1）。
 *
 * <p>为什么单独一张表而不是塞进 sys_config：这三个值互相咬合 —— 切片上限由
 * 向量模型的上下文窗口定，维度由向量模型定，向量库决定索引怎么建。放在一起，
 * 换模型时不会漏改其中一项，也不会出现「切片 2000 字、模型只能读 400 字」这种
 * 只在检索效果上体现、却查不出原因的错配。
 */
@Data
@TableName("kb_setting")
public class KbSetting {

    @TableId(type = IdType.AUTO)
    private Integer id;

    /** 向量模型名 */
    private String embeddingModel;

    /** 向量维度，换模型必改；改维度等于旧向量全部作废 */
    private Integer embeddingDim;

    /** 单片字数上限，不能超过模型上下文窗口 */
    private Integer chunkMaxChars;

    /** 单片字数下限，低于它并到相邻同类片 */
    private Integer chunkMinChars;

    /** 相邻片重叠字数，0 表示不重叠 */
    private Integer chunkOverlap;

    /** none 未启用 / qdrant / mysql */
    private String vectorStore;

    private String vectorUrl;

    /** local 本地 ONNX / bailian / siliconflow，云端那几家只留接口，暂未实现 */
    private String embeddingProvider;

    /** 本地模型目录，默认值来自 application.yml 的 ai.embedding.dir */
    private String embeddingPath;

    /** 查询侧前缀指令。bge-zh 系列建议带，检索侧带、入库侧不带（官方用法） */
    private String embeddingPrefix;

    /** 0 只用规则重排 / 1 再调交叉编码器 */
    private Integer rerankEnabled;

    /** 续切时每段的目标字数，和 chunk_max_chars 是两回事：后者是切片时的上限 */
    private Integer embedChunkChars;

    /** 超过这个 token 数就续切；bge 位置编码 512，留 2 给 CLS/SEP */
    private Integer embedMaxTokens;

    private LocalDateTime updatedAt;
}
