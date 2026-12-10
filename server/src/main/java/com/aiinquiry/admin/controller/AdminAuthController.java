package com.aiinquiry.admin.controller;

import com.aiinquiry.admin.dto.AdminDtos;
import com.aiinquiry.admin.entity.AdminUser;
import com.aiinquiry.admin.service.AdminAuthService;
import com.aiinquiry.common.ApiResponse;
import com.aiinquiry.common.auth.AdminContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/** 后台登录。三个口子：换令牌、取自己是谁、退出 */
@Tag(name = "后台登录")
@RestController
@RequestMapping("/api/admin/auth")
@RequiredArgsConstructor
public class AdminAuthController {

    private final AdminAuthService service;

    @Operation(summary = "登录", description = "账号密码对了返回令牌与权限码，前端按权限码渲染菜单")
    @PostMapping("/login")
    public ApiResponse<AdminDtos.LoginVO> login(@RequestBody LoginRequest req) {
        return ApiResponse.ok(service.login(req.getUsername(), req.getPassword()));
    }

    /**
     * 我是谁。
     *
     * 前端刷新页面后要凭令牌把菜单重新画出来，不能只依赖 localStorage 里那份 ——
     * 角色被改了、账号被停用了，本地那份不会自己变。
     */
    @Operation(summary = "当前管理员", description = "刷新页面后恢复身份与权限")
    @GetMapping("/me")
    public ApiResponse<AdminDtos.LoginVO> me() {
        AdminUser u = AdminContext.user();
        // 权限每次重新算：角色被改、账号被停用，本地那串码不会自己更新
        List<String> perms = new ArrayList<>(service.permsOf(u.getId()));
        AdminDtos.LoginVO vo = new AdminDtos.LoginVO();
        vo.setUser(service.toVO(u));
        vo.setPerms(perms);
        vo.setSuperAdmin(perms.contains(AdminAuthService.ALL));
        return ApiResponse.ok(vo);
    }

    @Operation(summary = "退出", description = "清掉令牌，这个令牌当场失效")
    @PostMapping("/logout")
    public ApiResponse<Void> logout() {
        service.logout(AdminContext.userId());
        return ApiResponse.ok();
    }

    @Data
    public static class LoginRequest {
        private String username;
        private String password;
    }
}
