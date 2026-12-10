package com.aiinquiry.common.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 哪些接口要登录、登录的是谁。
 *
 * 两套身份，两条链，路径不重叠：
 * · 患者（AuthInterceptor）：/api/patient、/api/consult —— 令牌来自 app_user，
 *   用于「这条记录是不是你的」；
 * · 管理员（AdminAuthInterceptor）：配置台的全部接口 —— 令牌来自 admin_user，
 *   用于「你能不能改这张表」。
 *
 * 口径都是「按业务模块整个圈」，不是「按接口逐个加」。后者漏一个就是一个洞，
 * 而且新加的接口默认敞开。这里反过来：模块整体要求登录，只有明确不需要身份的进白名单。
 */
@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;
    private final AdminAuthInterceptor adminAuthInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // ---------- 患者端 ----------
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/consult/**", "/api/patient/**", "/api/flow/**")
                .excludePathPatterns(
                        // 后台调试页的同一套接口：走管理员链，这里必须让开，
                        // 否则管理员在配置台点一下，会被要求「请重新登录（患者）」
                        "/api/flow/debug/**",
                        // 认人：还没有令牌的人才来调这几个
                        "/api/patient/login",
                        "/api/patient/signin",
                        "/api/patient/register",
                        "/api/patient/password-login",
                        "/api/patient/wx-login",
                        // 忘记密码：没登录才要用，两步都得让开
                        "/api/patient/forgot/send",
                        "/api/patient/forgot/reset",
                        "/api/patient/wx-callback",
                        // 人机校验：登录前就要取题面
                        "/api/patient/captcha",
                        "/api/patient/captcha/check",
                        // 退出：令牌本来就可能已经失效，这里不该回 401 让前端卡住
                        "/api/patient/logout");

        // ---------- 配置台 ----------
        registry.addInterceptor(adminAuthInterceptor).order(1)
                .addPathPatterns(
                        "/api/admin/**",
                        "/api/intents", "/api/intents/**",
                        "/api/agents", "/api/agents/**",
                        "/api/consult-records", "/api/consult-records/**",
                        "/api/kb", "/api/kb/**",
                        "/api/rag", "/api/rag/**",
                        // 问诊流程的调试副本：同一套逻辑挂在 /api/flow/debug 下，
                        // 患者那条链走 /api/flow，两条链按路径彻底分开，不靠请求头猜身份
                        "/api/flow/debug", "/api/flow/debug/**",
                        "/api/configs", "/api/configs/**")
                .excludePathPatterns(
                        // 后台唯一不需要令牌的入口
                        "/api/admin/auth/login",
                        // 协议正文：小程序登录页在登录前就要取，和后台权限无关
                        "/api/configs/docs",
                        // 患者端开关：登录入口开不开，页面加载时就得知道
                        "/api/configs/switches");
    }
}
