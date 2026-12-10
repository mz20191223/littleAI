package com.aiinquiry.admin.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 后台账号体系对外返回的形状。
 *
 * 单独一层而不直接吐实体：实体里有 passwordHash 和 token，
 * 直接返回等于把口令摘要和别人的会话令牌一起发出去。
 */
public class AdminDtos {

    /** 管理员账号，列表与详情共用 */
    @Data
    public static class AdminVO {
        private Integer id;
        private String username;
        private String displayName;
        private Integer status;
        private String remark;
        private LocalDateTime lastLoginAt;
        private LocalDateTime createdAt;
        /** 当前是否处于登录态：有令牌就算，停用后一律 false */
        private Boolean online;
        private List<Integer> roleIds = new ArrayList<>();
        private List<String> roleNames = new ArrayList<>();
    }

    /** 角色，带用户数和已勾的权限点 */
    @Data
    public static class RoleVO {
        private Integer id;
        private String code;
        private String name;
        private String remark;
        private Integer builtin;
        private Integer status;
        /** 有多少管理员在用这个角色 —— 删之前给个准数，别让人猜 */
        private Integer userCount;
        private List<Integer> permIds = new ArrayList<>();
    }

    /** 登录结果：令牌 + 这个人 + 他的权限码 */
    @Data
    public static class LoginVO {
        private String token;
        private AdminVO user;
        private List<String> perms = new ArrayList<>();
        /** 超管返回 true：前端据此放行所有菜单，不必依赖权限码清单 */
        private Boolean superAdmin;
    }

    /** 权限树的一个分组：一个模块，下面挂查看 / 编辑 */
    @Data
    public static class PermGroup {
        private String module;
        private String moduleName;
        private List<Item> items = new ArrayList<>();

        @Data
        public static class Item {
            private Integer id;
            private String code;
            private String name;
            private String action;
        }
    }

    /** 新增/编辑管理员。编辑时 password 留空表示不改密码 */
    @Data
    public static class AdminSaveReq {
        private String username;
        private String displayName;
        private String password;
        private Integer status;
        private String remark;
        private List<Integer> roleIds;
    }

    /** 新增/编辑角色。permIds 一起提交，省一次「保存后再去勾权限」的往返 */
    @Data
    public static class RoleSaveReq {
        private String code;
        private String name;
        private String remark;
        private Integer status;
        private List<Integer> permIds;
    }
}
