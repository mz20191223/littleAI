package com.aiinquiry.admin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 后台角色。
 *
 * builtin=1 的是内置超管：不许删、不许改权限。代码里按 code 直接放行，
 * 所以以后新增权限点不用回来补关联表 —— 要人记得补表的地方，一定会忘。
 */
@Data
@TableName("admin_role")
public class AdminRole {

    @TableId(type = IdType.AUTO)
    private Integer id;

    /** 角色码。SUPER_ADMIN 是代码认的那个，其余随便起 */
    private String code;

    private String name;

    private String remark;

    private Integer builtin;

    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
