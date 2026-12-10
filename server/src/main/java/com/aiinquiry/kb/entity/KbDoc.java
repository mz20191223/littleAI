package com.aiinquiry.kb.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识文档：一次上传一行。
 *
 * <p>文件本身不进数据库，只存落地路径 —— 教材动辄几十兆，塞进 BLOB 之后
 * 备份、迁移、翻页全变慢，而且没法直接用文本编辑器打开核对。
 */
@Data
@TableName("kb_doc")
public class KbDoc {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 文档标题，上传时填 */
    private String title;

    private String fileName;

    private String filePath;

    private Long fileSize;

    /** pdf / docx / txt …… */
    private String fileExt;

    /** 解析出的正文字数 */
    private Integer charCount;

    /** 切出多少片 */
    private Integer chunkCount;

    /** 上传时勾选的分类ID，英文逗号分隔；空 = 未指定 */
    private String categoryIds;

    /** 0 已解析待切 / 1 已切片 / 2 切片失败 */
    private Integer status;

    private String failReason;

    private String uploader;

    private Integer uploaderId;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
