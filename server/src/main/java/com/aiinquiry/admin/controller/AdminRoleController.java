package com.aiinquiry.admin.controller;

import com.aiinquiry.admin.dto.AdminDtos;
import com.aiinquiry.admin.service.AdminRoleService;
import com.aiinquiry.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 角色与权限配置。
 *
 * 权限树是只读的（由 admin_permission 表给出），这里只负责「给角色勾哪些」。
 * 权限点跟代码走：加一个模块要同时在拦截器的路径映射里加一行，
 * 光在页面上加一条权限码不会让接口被拦住 —— 那种「配了但没生效」比没配更危险。
 */
@Tag(name = "角色与权限")
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminRoleController {

    private final AdminRoleService service;

    @Operation(summary = "角色列表", description = "带用户数和已勾的权限点")
    @GetMapping("/roles")
    public ApiResponse<List<AdminDtos.RoleVO>> list() {
        return ApiResponse.ok(service.list());
    }

    @Operation(summary = "新增角色", description = "permIds 一起提交，省一次往返")
    @PostMapping("/roles")
    public ApiResponse<AdminDtos.RoleVO> create(@RequestBody AdminDtos.RoleSaveReq req) {
        return ApiResponse.ok(service.save(req, null));
    }

    @Operation(summary = "编辑角色", description = "内置超管角色只能改显示名与备注")
    @PutMapping("/roles/{id}")
    public ApiResponse<AdminDtos.RoleVO> update(@PathVariable Integer id,
                                                @RequestBody AdminDtos.RoleSaveReq req) {
        return ApiResponse.ok(service.save(req, id));
    }

    @Operation(summary = "删除角色", description = "内置角色、还有人在用的都删不掉")
    @DeleteMapping("/roles/{id}")
    public ApiResponse<Void> remove(@PathVariable Integer id) {
        service.remove(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "权限树", description = "按模块分组，给角色编辑的勾选面板用")
    @GetMapping("/permissions")
    public ApiResponse<List<AdminDtos.PermGroup>> perms() {
        return ApiResponse.ok(service.permGroups());
    }
}
