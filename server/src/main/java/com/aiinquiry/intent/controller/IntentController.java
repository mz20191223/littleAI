package com.aiinquiry.intent.controller;

import com.aiinquiry.common.ApiResponse;
import com.aiinquiry.common.PageVO;
import com.aiinquiry.intent.dto.IntentSaveRequest;
import com.aiinquiry.intent.dto.IntentVO;
import com.aiinquiry.intent.service.IntentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "意图管理", description = "两级意图树。一级如「问诊」，二级如「辨证问诊」。同一上级下不重名；删一级前必须先清空二级。")
@RestController
@RequestMapping("/api/intents")
@RequiredArgsConstructor
public class IntentController {

    private final IntentService service;

    @Operation(summary = "意图列表 / 搜索",
            description = "keyword 同时匹配名称和备注；level、status 可选过滤。二级意图带 path（如「问诊 / 辨证问诊」）。传 size 时分页，不传返回全量。")
    @GetMapping
    public ApiResponse<PageVO<IntentVO>> list(
            @Parameter(description = "关键词，匹配名称或备注") @RequestParam(required = false) String keyword,
            @Parameter(description = "层级：1 一级 / 2 二级") @RequestParam(required = false) Integer level,
            @Parameter(description = "状态：1 启用 / 0 停用") @RequestParam(required = false) Integer status,
            @Parameter(description = "页码，从 1 开始") @RequestParam(required = false) Integer page,
            @Parameter(description = "每页条数，不传则返回全量") @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(service.list(keyword, level, status, page, size));
    }

    @Operation(summary = "意图树", description = "一级意图带 children，给下拉框和配置页用。")
    @GetMapping("/tree")
    public ApiResponse<List<IntentVO>> tree() {
        return ApiResponse.ok(service.tree());
    }

    @Operation(summary = "新增意图",
            description = "不传 parentId 或传 0 = 一级意图。层级由 parentId 自动推导，前端不用传 level。")
    @PostMapping
    public ApiResponse<IntentVO> create(@Valid @RequestBody IntentSaveRequest req) {
        return ApiResponse.ok(service.create(req));
    }

    @Operation(summary = "修改意图",
            description = "parentId 不传 = 保持原上级；传 0 = 提升为一级。只传要改的字段，其余保持不变。")
    @PutMapping("/{id}")
    public ApiResponse<IntentVO> update(@Parameter(description = "意图 ID") @PathVariable Integer id,
                                        @Valid @RequestBody IntentSaveRequest req) {
        return ApiResponse.ok(service.update(id, req));
    }

    @Operation(summary = "删除意图", description = "一级意图下还有二级时不允许删除，返回 409。")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@Parameter(description = "意图 ID") @PathVariable Integer id) {
        service.delete(id);
        return ApiResponse.ok();
    }
}
