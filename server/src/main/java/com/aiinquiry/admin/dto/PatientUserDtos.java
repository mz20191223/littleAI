package com.aiinquiry.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 患者用户管理的数据形状。
 *
 * 刻意不带 password_hash 和 token —— 后台要看的是「谁在用、用到什么程度」，
 * 不需要也不该看到口令摘要和登录令牌。
 */
public class PatientUserDtos {

    @Data
    @Schema(description = "患者用户列表行")
    public static class UserVO {
        private Integer id;

        @Schema(description = "登录账号，游客为空")
        private String username;

        @Schema(description = "昵称")
        private String nickname;

        @Schema(description = "来源：注册 / 游客 / 小程序")
        private String source;

        @Schema(description = "问诊次数")
        private Integer recordCount;

        @Schema(description = "建档就诊人数")
        private Integer memberCount;

        private LocalDateTime createdAt;

        private LocalDateTime lastActiveAt;
    }

    @Data
    @Schema(description = "患者用户详情")
    public static class DetailVO {
        private UserVO user;

        @Schema(description = "设备号，游客身份的凭据")
        private String deviceId;

        @Schema(description = "微信 openid，小程序登录才有")
        private String openId;

        @Schema(description = "这个账号建的就诊人档案")
        private List<MemberBrief> members;
    }

    @Data
    @Schema(description = "就诊人档案摘要")
    public static class MemberBrief {
        private Integer id;
        private String name;
        private String relation;
        private Integer gender;
        private LocalDate birthday;
        private Integer status;
    }
}
