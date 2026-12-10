package com.aiinquiry.patient.dto;

import lombok.Data;

/** 忘记密码三步共用的请求体：发短码只用 username，改密三步都要 */
@Data
public class ForgotRequest {
    private String username;
    /** 公众号回给患者的验证码 */
    private String code;
    /** 新密码 */
    private String newPassword;
}
