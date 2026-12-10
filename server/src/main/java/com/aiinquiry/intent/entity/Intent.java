package com.aiinquiry.intent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 意图。一级 intent（level=1，parentId=0）与二级 intent（level=2，parentId 指向一级）同表。
 */
@Data
@TableName("intent")
public class Intent {

    @TableId(type = IdType.AUTO)
    private Integer id;

    /** 上级意图 ID，0 表示一级 */
    private Integer parentId;

    /** 层级：1 一级 / 2 二级 */
    private Integer level;

    /** 意图名称 */
    private String name;

    /** 业务编码，可空 */
    private String code;

    /** 备注 */
    private String remark;

    /** 排序，小的在前 */
    private Integer sort;

    /** 1 启用 / 0 停用 */
    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
