package com.aiinquiry.admin.controller;

import com.aiinquiry.admin.dto.AdminDtos;
import com.aiinquiry.admin.service.AdminUserService;
import com.aiinquiry.common.ApiResponse;
import com.aiinquiry.common.auth.AdminContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理员账号管理。
 *
 * 写接口需要 admin_user:edit（拦截器按路径判），所以「能看列表」和「能加人」
 * 可以分给不同角色 —— 这正是要权限点的原因：运营看得到谁在用，但不该能给人开超管。
 */
@Tag(name = "管理员账号")
@RestController
@RequestMapping("/api/admin/users")
@RequiredArgsConstructor
public class AdminUserController {

    private final AdminUserService service;

    @Operation(summary = "账号列表", description = "keyword 同时匹配登录名和显示名")
    @GetMapping
    public ApiResponse<List<AdminDtos.AdminVO>> list(@RequestParam(required = false) String keyword) {
        return ApiResponse.ok(service.list(keyword));
    }

    @Operation(summary = "新增账号")
    @PostMapping
    public ApiResponse<AdminDtos.AdminVO> create(@RequestBody AdminDtos.AdminSaveReq req) {
        return ApiResponse.ok(service.save(req, null, AdminContext.userId()));
    }

    @Operation(summary = "编辑账号", description = "password 留空表示不改密码；改密码会强制这个账号重新登录")
    @PutMapping("/{id}")
    public ApiResponse<AdminDtos.AdminVO> update(@PathVariable Integer id,
                                                 @RequestBody AdminDtos.AdminSaveReq req) {
        return ApiResponse.ok(service.save(req, id, AdminContext.userId()));
    }

    @Operation(summary = "重置密码", description = "管理员忘密码时由有权限的人代改")
    @PutMapping("/{id}/password")
    public ApiResponse<Void> resetPassword(@PathVariable Integer id, @RequestBody PasswordRequest req) {
        service.resetPassword(id, req.getPassword());
        return ApiResponse.ok();
    }

    @Operation(summary = "启停账号", description = "停用会清掉令牌，正在用的会话当场失效")
    @PutMapping("/{id}/status")
    public ApiResponse<Void> toggle(@PathVariable Integer id, @RequestBody StatusRequest req) {
        service.toggle(id, req.getStatus(), AdminContext.userId());
        return ApiResponse.ok();
    }

    @Data
    public static class PasswordRequest {
        private String password;
    }

    @Data
    public static class StatusRequest {
        private Integer status;
    }
}
