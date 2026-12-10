package com.aiinquiry.admin.controller;

import com.aiinquiry.admin.dto.PatientUserDtos;
import com.aiinquiry.admin.service.PatientUserService;
import com.aiinquiry.common.ApiResponse;
import com.aiinquiry.common.PageVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台查看患者用户（只读）。
 *
 * 路径挂在 admin 下，走后台管理员鉴权；模块码是 patient_user，
 * 需要在 AdminAuthInterceptor 和 admin_permission 表各登记一次。
 */
@Tag(name = "患者用户")
@RestController
@RequestMapping("/api/admin/patient-users")
@RequiredArgsConstructor
public class PatientUserController {

    private final PatientUserService service;

    @Operation(summary = "患者用户列表", description = "keyword 匹配账号、昵称、设备号；带问诊次数和建档人数。新的活跃排前面。")
    @GetMapping
    public ApiResponse<PageVO<PatientUserDtos.UserVO>> list(
            @Parameter(description = "关键词") @RequestParam(required = false) String keyword,
            @Parameter(description = "页码，从 1 开始") @RequestParam(required = false) Integer page,
            @Parameter(description = "每页条数") @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(service.list(keyword, page, size));
    }

    @Operation(summary = "患者用户详情", description = "设备号、openid 和这个账号建的就诊人档案。不返回口令摘要和令牌。")
    @GetMapping("/{id}")
    public ApiResponse<PatientUserDtos.DetailVO> detail(@Parameter(description = "用户 ID") @PathVariable Integer id) {
        return ApiResponse.ok(service.detail(id));
    }
}
