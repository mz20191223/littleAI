package com.aiinquiry.admin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 角色与权限点的关联。给角色勾了哪些权限，就落在这里 */
@Data
@TableName("admin_role_permission")
public class AdminRolePermission {

    @TableId(type = IdType.AUTO)
    private Integer id;

    private Integer roleId;

    private Integer permissionId;
}
