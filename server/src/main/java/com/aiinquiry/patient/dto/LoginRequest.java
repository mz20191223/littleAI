package com.aiinquiry.patient.dto;

import lombok.Data;

/**
 * 登录 / 认人。
 *
 * 两条路共用一张 app_user：
 * ① 小程序：传 openId（后端用 code 换，换完把 openid 交给这里）；
 * ② H5 过渡期：传 deviceId（前端存本地的一串随机码）。
 * 两个都传也行，先按 openId 找，找不到再用 deviceId 认领那一行，
 * 这样患者先在小程序用过、后来又在 H5 打开，档案不会变成两份。
 */
@Data
public class LoginRequest {

    /** 小程序 wx.login 拿到的 code，只在 /wx-login 用；后端换完 openid 就丢，不保存 */
    private String code;

    private String openId;

    private String deviceId;

    private String nickname;
}
