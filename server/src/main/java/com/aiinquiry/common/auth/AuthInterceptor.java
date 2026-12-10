package com.aiinquiry.common.auth;

import com.aiinquiry.common.BizException;
import com.aiinquiry.patient.entity.AppUser;
import com.aiinquiry.patient.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 接口鉴权：每个请求先认人，再进业务。
 *
 * 之前为什么是裸的：患者端只做了「服务端按 userId 过滤」，看着像挡住了，
 * 其实 userId 是客户端在请求里自己填的 —— 想查谁的记录就填谁的号。
 * 这层拦下来以后，控制器一律从 AuthContext 取账号号，不再读请求体。
 *
 * 令牌从哪来：登录（或游客认人）时 app_user.token 生成一串随机值下发，
 * 之后每个请求带 Authorization: Bearer &lt;token&gt;。
 * 一台设备一个令牌，重新登录即换新，老令牌同时失效 —— 这是有意的，
 * 手机上「在别处登录把这边挤下线」正是患者预期的行为。
 *
 * 为什么不用 JWT：现在就一个服务、一张 token 列，查库一次就能认人，
 * 退出登录也能真失效。JWT 无状态省的那次查询，在这里换不来什么，
 * 却要把「退出后 cookie 还在」这类问题留给自己解释。
 */
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    private static final String BEARER = "Bearer ";

    private final AuthService authService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 浏览器的跨域预检不带自定义头，拦下来会让所有正常请求都先撞一次 401
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        AuthContext.clear();
        String token = tokenOf(request);
        AppUser user = authService.byToken(token);
        if (user == null) {
            throw BizException.unauthorized("登录已失效，请重新登录");
        }
        AuthContext.set(user);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        // 线程要还给线程池，身份必须擦掉
        AuthContext.clear();
    }

    /**
     * 标准头优先；X-Token 是给小程序留的后路 ——
     * 早期小程序端把令牌放在自定义头里，改前端不如兼容一下，
     * 反正两个都只认服务端下发的原值，不存在被伪造的空间。
     */
    private String tokenOf(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith(BEARER)) {
            String t = auth.substring(BEARER.length()).trim();
            if (!t.isEmpty()) {
                return t;
            }
        }
        String alt = request.getHeader("X-Token");
        return alt == null ? null : alt.trim();
    }
}
