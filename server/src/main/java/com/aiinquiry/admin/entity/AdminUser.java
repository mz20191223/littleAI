package com.aiinquiry.admin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 后台管理员。
 *
 * 和患者 app_user 刻意分开：患者令牌是「一台设备一个，换设备挤下线」，
 * 管理员要是也这样，一个人在电脑登录就把患者正在填的会话挤掉；
 * 而且患者表混进管理员，以后统计患者数、做封号都得先排除一遍。
 */
@Data
@TableName("admin_user")
public class AdminUser {

    @TableId(type = IdType.AUTO)
    private Integer id;

    private String username;

    /** 界面上显示的名字。账号名可能是拼音，患者记录里落到的是这个 */
    private String displayName;

    /** PBKDF2 摘要，与患者端同一个 Password 类 */
    private String passwordHash;

    /** 当前令牌。重新登录即换新，旧令牌当场失效 */
    private String token;

    /** 1 启用 / 0 停用。停用时令牌一并清空，不然停用只挡住新登录 */
    private Integer status;

    private LocalDateTime lastLoginAt;

    private String remark;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
