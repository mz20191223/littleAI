package com.aiinquiry.patient.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 患者账号：只用来认「这份档案归谁」。
 *
 * 小程序阶段认 openid，H5 阶段认设备号，两者落在同一行上 —— 先有哪个都行，
 * 另一个留空。微信能给的只有 openid，姓名性别生日一概拿不到，
 * 所以这张表不存任何资料，资料全在 patient_member 里由患者自己填。
 */
@Data
@TableName("app_user")
public class AppUser {

    @TableId(type = IdType.AUTO)
    private Integer id;

    /** 登录名。游客账号为空 —— 唯一索引允许多个 NULL，所以游客和注册用户能共存一张表 */
    private String username;

    /** PBKDF2 摘要，绝不存明文；格式见 Password 类 */
    private String passwordHash;

    /** 当前登录令牌，登录时刷新、退出清空。一台设备一个，暂不支持多端并存 */
    private String token;

    /** 微信 openid，小程序登录后写入 */
    private String openId;

    /** H5 阶段临时身份；小程序接上后这一行可并到 openid 行 */
    private String deviceId;

    /** 患者自填昵称，不取自微信 */
    private String nickname;

    private LocalDateTime createdAt;

    private LocalDateTime lastActiveAt;
}
