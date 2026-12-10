package com.aiinquiry.common.auth;

import com.aiinquiry.admin.entity.AdminUser;

import java.util.Set;

/**
 * 当前这次请求的管理员身份。
 *
 * 和患者的 AuthContext 分开存：两套令牌、两套权限，混在一个 ThreadLocal 里，
 * 一旦有接口同时被两边访问，就会出现「患者拿患者令牌读到了后台数据」这种事。
 * 分开存以后，取不到就是取不到，不会互相兜底。
 */
public final class AdminContext {

    private static final ThreadLocal<AdminUser> USER = new ThreadLocal<>();
    private static final ThreadLocal<Set<String>> PERMS = new ThreadLocal<>();

    private AdminContext() {
    }

    public static void set(AdminUser user, Set<String> perms) {
        USER.set(user);
        PERMS.set(perms);
    }

    public static AdminUser user() {
        return USER.get();
    }

    public static Integer userId() {
        AdminUser u = USER.get();
        return u == null ? null : u.getId();
    }

    public static String displayName() {
        AdminUser u = USER.get();
        if (u == null) {
            return null;
        }
        return u.getDisplayName() == null || u.getDisplayName().isBlank() ? u.getUsername() : u.getDisplayName();
    }

    public static boolean superAdmin() {
        Set<String> p = PERMS.get();
        return p != null && p.contains("*");
    }

    /** 有没有这个权限码；超管恒为 true */
    public static boolean can(String code) {
        if (superAdmin()) {
            return true;
        }
        Set<String> p = PERMS.get();
        return p != null && code != null && p.contains(code);
    }

    public static void clear() {
        USER.remove();
        PERMS.remove();
    }
}
