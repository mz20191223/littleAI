package com.aiinquiry.common.auth;

import com.aiinquiry.admin.entity.AdminUser;
import com.aiinquiry.admin.service.AdminAuthService;
import com.aiinquiry.common.BizException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Map;
import java.util.Set;

/**
 * 后台鉴权：先认管理员，再查这个模块他有没有权限。
 *
 * 为什么要按路径映射模块，而不是每个接口手动标注解：这套后台有十几个控制器、
 * 上百个接口，标注解一定会漏，而漏掉的那个默认是「谁都能调」。
 * 反过来按路径圈，新增控制器只要在下面这张表里加一行；忘了加，
 * 请求会因为拿不到模块信息直接拒绝 —— 漏配的结果是打不开，不是敞开。
 *
 * 动作只有两档：GET 算查看，其余算编辑。这个后台的读写边界就是这么粗，
 * 再细分要一整套注解 + 每个接口判断，收益对不上。
 */
@Component
@RequiredArgsConstructor
public class AdminAuthInterceptor implements HandlerInterceptor {

    private static final String BEARER = "Bearer ";

    /** 路径首段（或 admin 下的第二段）→ 模块码，与 admin_permission.module 对应 */
    private static final Map<String, String> MODULE_BY_PATH = Map.ofEntries(
            Map.entry("intents", "intent"),
            Map.entry("agents", "intent"),
            Map.entry("symptoms", "symptom"),
            Map.entry("consult-records", "record"),
            // 后台的「问诊流程（调试）」走同一套引擎的调试挂载点。
            // 不登记就 403 —— 这个拦截器只认登记过的路径，忘了登记不会静默放行，而是当场拒绝。
            Map.entry("flow", "record"),
            Map.entry("configs", "config"),
            Map.entry("kb/bases", "kb_base"),
            Map.entry("kb/categories", "kb_category"),
            Map.entry("kb/docs", "kb_chunk"),
            Map.entry("kb/chunks", "kb_chunk"),
            Map.entry("kb/setting", "kb_chunk"),
            Map.entry("kb/split", "kb_split"),
            // 向量入库/检索归知识库权限：能管切片的人才能决定它进不进检索池
            Map.entry("rag", "kb_chunk"),
            Map.entry("admin/users", "admin_user"),
            Map.entry("admin/roles", "admin_role"),
            Map.entry("admin/permissions", "admin_role"),
            // 患者用户：只读，单独成模块，跟后台管理员账号分开
            Map.entry("admin/patient-users", "patient_user"));

    /** 只认人、不查权限的路径：登录后取自己的信息和退出 */
    private static final Set<String> AUTH_ONLY = Set.of("admin/auth", "admin/auth/me", "admin/auth/logout");

    private final AdminAuthService authService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        AdminContext.clear();
        AdminUser user = authService.byToken(tokenOf(request));
        if (user == null) {
            throw BizException.unauthorized("后台登录已失效，请重新登录");
        }
        Set<String> perms = authService.permsOf(user.getId());
        AdminContext.set(user, perms);

        String key = pathKey(request.getRequestURI());
        if (AUTH_ONLY.contains(key)) {
            return true;
        }
        String module = MODULE_BY_PATH.get(key);
        if (module == null) {
            // 没登记的路径一律拒绝：新增控制器忘了登记，会立刻表现为 403，
            // 而不是悄悄变成「谁都能调」
            throw BizException.forbidden("这个接口没有登记权限归属：" + key);
        }
        String action = HttpMethod.GET.matches(request.getMethod()) ? "view" : "edit";
        if (!AdminContext.can(module + ":" + action)) {
            throw BizException.forbidden("没有权限做这件事（需要 " + module + ":" + action + "）");
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        AdminContext.clear();
    }

    /**
     * 取出「模块键」：普通接口取 /api 后第一段，后台账号相关取 admin 下的第二段。
     * 例：/api/symptoms/12 → symptoms；/api/admin/users/3 → admin/users
     */
    private String pathKey(String uri) {
        int i = uri.indexOf("/api/");
        String rest = i >= 0 ? uri.substring(i + 5) : uri;
        String[] parts = rest.split("/");
        if (parts.length == 0) {
            return "";
        }
        // admin 与 kb 都是「一个控制器装多类资源」，权限粒度在第二段
        if (("admin".equals(parts[0]) || "kb".equals(parts[0])) && parts.length >= 2) {
            return parts[0] + "/" + parts[1];
        }
        return parts[0];
    }

    private String tokenOf(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith(BEARER)) {
            String t = auth.substring(BEARER.length()).trim();
            if (!t.isEmpty()) {
                return t;
            }
        }
        String alt = request.getHeader("X-Admin-Token");
        return alt == null ? null : alt.trim();
    }
}
