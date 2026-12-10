package com.aiinquiry.system.controller;

import com.aiinquiry.common.ApiResponse;
import com.aiinquiry.system.entity.SysConfig;
import com.aiinquiry.system.service.SysConfigService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 系统配置。用户服务协议、隐私政策这类文本走这里，改文案不用发版。
 * 读接口不鉴权：登录页在登录之前就要能显示协议。
 */
@Tag(name = "系统配置", description = "协议、政策等纯文本配置。后台可改，小程序登录前现取。")
@RestController
@RequestMapping("/api/configs")
@RequiredArgsConstructor
public class SysConfigController {

    private final SysConfigService service;

    @Operation(summary = "全部配置", description = "后台列表用")
    @GetMapping
    public ApiResponse<List<SysConfig>> list() {
        return ApiResponse.ok(service.list());
    }

    @Operation(summary = "协议类正文", description = "给小程序登录页用，登录前即可取，不鉴权")
    @GetMapping("/docs")
    public ApiResponse<List<SysConfig>> docs() {
        return ApiResponse.ok(service.docs());
    }

    /**
     * 患者端开关：登录入口开不开这类「功能级」配置。
     * 同样不鉴权 —— 页面在登录之前就要知道自己该不该显示登录入口。
     */
    @Operation(summary = "患者端开关", description = "键值对，如 h5_login_enabled=0。只放行公开开关")
    @GetMapping("/switches")
    public ApiResponse<Map<String, String>> switches() {
        return ApiResponse.ok(service.publicSwitches());
    }

    @Operation(summary = "单项配置", description = "按 config_key 取")
    @GetMapping("/{key}")
    public ApiResponse<SysConfig> one(@PathVariable String key) {
        return ApiResponse.ok(service.get(key));
    }

    @Operation(summary = "保存配置", description = "键不可改，只能改名称与正文")
    @PutMapping("/{key}")
    public ApiResponse<SysConfig> save(@PathVariable String key, @RequestBody SaveRequest req) {
        return ApiResponse.ok(service.save(key, req.getConfigName(), req.getConfigValue(), req.getRemark()));
    }

    @Data
    public static class SaveRequest {
        private String configName;
        private String configValue;
        private String remark;
    }
}
