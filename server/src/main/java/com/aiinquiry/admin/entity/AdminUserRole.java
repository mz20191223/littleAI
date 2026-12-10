package com.aiinquiry.admin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 管理员与角色的关联。一个管理员可以有多个角色，权限取并集 */
@Data
@TableName("admin_user_role")
public class AdminUserRole {

    @TableId(type = IdType.AUTO)
    private Integer id;

    private Integer userId;

    private Integer roleId;
}
