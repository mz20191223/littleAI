package com.aiinquiry.kb.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 拆分出来的子文档。
 *
 * <p>状态只有四档，一条道往前走：
 * 0 候选（只是预览，还没点确认）→ 1 已解析待切分 → 2 已切分待审核 → 3 已切分已审核。
 * 预览阶段就落库，是为了刷新页面、关掉浏览器回来还能接着确认；这时候不生成文件，磁盘上不留垃圾。
 */
@Data
@TableName("kb_split_doc")
public class KbSplitDoc {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long jobId;

    /** 在原书里的先后顺序，从 1 开始 */
    private Integer seq;

    /** 子文档名，默认取主标题，可人工改 */
    private String title;

    /** 原始主标题，改名后留底做溯源 */
    private String originTitle;

    /** 标题路径，如 各论/第一章 肺系病证/感冒 */
    private String path;

    private Integer level;

    private Integer charCount;

    /** 它下面还有几个子标题 —— 用来判断这一份是不是完整的小文档 */
    private Integer childCount;

    /** 正文开头，给确认页看切的位置对不对 */
    private String preview;

    /** 在原件 bodyElements 里的区间，生成子文件时按它裁剪 */
    private Integer blockStart;

    private Integer blockEnd;

    /** 0 候选 / 1 已解析待切分 / 2 已切分待审核 / 3 已切分已审核 */
    private Integer status;

    /** 确认后生成的文件；没确认就一直是空 */
    private String filePath;

    private Integer chunkCount;

    /** 切法：heading / numbering / paragraph / fixed；空 = 还没切 */
    private String chunkMethod;

    /** 归属知识库；切片时才定下来，空表示还没切 */
    private Integer baseId;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
