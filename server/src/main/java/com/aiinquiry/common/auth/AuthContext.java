package com.aiinquiry.common.auth;

import com.aiinquiry.patient.entity.AppUser;

/**
 * 当前请求是谁在调。
 *
 * 只放一个线程变量，不放别的：控制器要判断「这是谁的数据」时看这一处，
 * 不去读请求体里带的 userId —— 那是客户端自己填的，填谁的都行。
 *
 * 用完必须清（AuthInterceptor 在 afterCompletion 里清）。
 * 线程池复用线程，不清理的话下一个请求会捡到上一个人的身份 —— 这类 bug
 * 只在并发时出现，本地一个人点时永远复现不了。
 */
public final class AuthContext {

    private static final ThreadLocal<AppUser> HOLDER = new ThreadLocal<>();

    private AuthContext() {
    }

    public static void set(AppUser user) {
        HOLDER.set(user);
    }

    public static AppUser user() {
        return HOLDER.get();
    }

    /** 当前账号号；没登录就是 null */
    public static Integer userId() {
        AppUser u = HOLDER.get();
        return u == null ? null : u.getId();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
