package com.aiinquiry.patient.dto;

import lombok.Data;

/**
 * 登录结果：只回账号号，不回 openid —— 前端不需要它，也不该拿到。
 */
@Data
public class UserVO {

    private Integer userId;

    /** 登录名。为空表示这是游客账号，记录只跟这台设备走 */
    private String username;

    /**
     * 打码后的登录名，界面上只显示这个。
     *
     * 账号是患者自己起的，可能是手机号，也可能是 `zhangsan88` 这种名字 ——
     * 所以不能假设一定有 11 位数字，得按长度分档遮，短的遮得狠一点。
     * 打码放在服务端算：前端只拿到打码值，翻 localStorage 也翻不到完整的。
     */
    private String usernameMasked;

    /**
     * 留头留尾、中间吃掉，让人认得出「这是我」，又不至于被旁边的人抄走。
     *
     * 11 位纯数字单独一档（大概率是手机号）：留前三后四，用户一眼能对上号；
     * 其余账号按长度分档，5-6 位这种短名字只留首尾各一个字符，
     * 否则 `abcde` 遮成 `ab***de` 等于没遮。
     */
    public static String mask(String name) {
        if (name == null || name.isBlank()) {
            return "";
        }
        String v = name.trim();
        int n = v.length();
        if (n == 1) {
            return "*";
        }
        if (n == 2) {
            return v.charAt(0) + "*";
        }
        if (n <= 4) {
            return v.charAt(0) + "***";
        }
        if (n == 11 && v.chars().allMatch(Character::isDigit)) {
            return v.substring(0, 3) + "****" + v.substring(7);
        }
        if (n <= 6) {
            return v.charAt(0) + "***" + v.charAt(n - 1);
        }
        return v.substring(0, 2) + "****" + v.substring(n - 2);
    }

    /** 登录令牌，前端存本地，下次直接认 */
    private String token;

    private String nickname;

    /**
     * true 表示这次不是「登录成功」，而是「顺手建了个号」。
     * 前端据此改一句话：新用户该知道自己刚建了账号，否则下次换设备会找不到。
     */
    private Boolean created;
}
