package com.aiinquiry.consult.controller;

import com.aiinquiry.common.ApiResponse;
import com.aiinquiry.common.PageVO;
import com.aiinquiry.consult.dto.RecordDetailVO;
import com.aiinquiry.consult.dto.RecordVO;
import com.aiinquiry.consult.service.ConsultRecordService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台·问诊记录。
 *
 * 路径刻意避开 /api/consult：那边有个 /api/consult/{sessionId}，
 * 把记录挂在下面会让 records 被当成一个会话号。
 */
@Tag(name = "问诊记录", description = "每次问诊的对话、工作流溯源与结论。后台回溯和排查用。")
@RestController
@RequestMapping("/api/consult-records")
@RequiredArgsConstructor
public class ConsultRecordController {

    private final ConsultRecordService service;

    @Operation(summary = "问诊记录列表", description = "keyword 匹配姓名、第一句原话、症状名、结论证候。新的排前面。")
    @GetMapping
    public ApiResponse<PageVO<RecordVO>> list(
            @Parameter(description = "关键词") @RequestParam(required = false) String keyword,
            @Parameter(description = "状态：进行中 / 已完成 / 患者重来") @RequestParam(required = false) String status,
            @Parameter(description = "档位：确定 / 倾向 / 候选 / 信息不足") @RequestParam(required = false) String certainty,
            @Parameter(description = "页码，从 1 开始") @RequestParam(required = false) Integer page,
            @Parameter(description = "每页条数，不传返回全量") @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(service.list(keyword, status, certainty, page, size));
    }

    @Operation(summary = "问诊记录详情", description = "整段对话 + 工作流溯源 + 结论，都是问诊当时那一版数据。")
    @GetMapping("/{id}")
    public ApiResponse<RecordDetailVO> detail(@Parameter(description = "记录 ID") @PathVariable Long id) {
        return ApiResponse.ok(service.detail(id));
    }

    @Operation(summary = "删除问诊记录", description = "真删。记录里含患者原话和既往史，患者要求删除时用这个。")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> remove(@Parameter(description = "记录 ID") @PathVariable Long id) {
        service.remove(id);
        return ApiResponse.ok();
    }
}
