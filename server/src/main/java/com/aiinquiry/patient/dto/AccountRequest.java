package com.aiinquiry.patient.dto;

import lombok.Data;

/**
 * 账号密码相关的入参。登录、退出共用 —— 字段少，没必要拆几个类。
 * 「注册」不再是独立动作，所以这里不带注册专用字段。
 */
@Data
public class AccountRequest {

    /** 4-20 位字母数字下划线；没被人占用就当场建号 */
    private String username;

    /** 6-32 位，只在前端做长度提示，真正的校验在后端 */
    private String password;

    /** 建号时用：把这台设备的游客记录升级成正式账号，而不是另起一份 */
    private String deviceId;

    /** 只退出时用 */
    private String token;

    /** 滑块验证的题号，来自 /patient/captcha */
    private String captchaId;

    /** 滑块松手时的横坐标，按原图像素折算后报上来 */
    private Integer captchaX;
}
