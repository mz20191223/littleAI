package com.aiinquiry.kb.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 拆分任务：一次上传一行，列表上看到的也是这一行。
 *
 * <p>它和 {@link KbDoc} 不是一回事：KbDoc 是「一份准备切片的文档」，
 * 拆分任务只是「一本书 → 按某层标题拆成多份」这件事本身，拆出来的每份才有资格成为 KbDoc。
 */
@Data
@TableName("kb_split_job")
public class KbSplitJob {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String title;

    private String fileName;

    private String filePath;

    private Long fileSize;

    private String fileExt;

    /** 全文正文字数 */
    private Integer charCount;

    /** 识别到几层标题 */
    private Integer levelCount;

    /**
     * 用哪种切法：bookmark（PDF 书签）/ style（Word 标题样式）/
     * font（字号层级）/ numbering（正文编号）
     */
    private String strategy;

    /** 按第几层拆，从 1 开始 */
    private Integer pickedLevel;

    /** 该层识别出多少份候选 */
    private Integer candidateCount;

    /** 确认拆出多少份；0 = 还没确认 */
    private Integer docCount;

    /** 0 待确认 / 1 已拆分 / 2 已作废 / 3 拆分失败 / 4 正在生成 */
    private Integer status;

    /** 生成中给页面看的一句话进度，如「正在识别表格 12/113」 */
    private String progress;

    private String failReason;

    private String uploader;

    private Integer uploaderId;

    /** 确认拆分的人与时间 */
    private String confirmedBy;

    private Integer confirmedById;

    private LocalDateTime confirmedAt;

    /** 最后一次改动的人（换层级重扫、改子文档名都算） */
    private String updatedBy;

    private Integer updatedById;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
