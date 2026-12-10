package com.aiinquiry.patient.dto;

import lombok.Data;

/**
 * 字符图形验证码的题面。
 *
 * 只把「图」给前端，字符答案一个字都不回 —— 回了等于把答案发出去。
 */
@Data
public class CaptchaVO {

    /** 这一张的唯一号，输对之后拿它去换登录资格 */
    private String id;

    /** 验证码图片，data:image/png;base64,... 直接塞 img 的 src */
    private String img;
}
