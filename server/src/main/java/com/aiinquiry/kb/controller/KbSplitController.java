package com.aiinquiry.kb.controller;

import com.aiinquiry.common.ApiResponse;
import com.aiinquiry.common.PageVO;
import com.aiinquiry.kb.dto.KbSplitConfirmRequest;
import com.aiinquiry.kb.dto.KbSplitJobVO;
import com.aiinquiry.kb.dto.KbSlicePlanVO;
import com.aiinquiry.kb.dto.KbSliceRequest;
import com.aiinquiry.kb.service.KbSliceService;
import com.aiinquiry.kb.service.KbSplitService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Tag(name = "拆分管理", description = "一本教材 → 按标题层级预览会拆成几份 → 人工确认 → 生成子文档（已解析待切分）")
@RestController
@RequestMapping("/api/kb/split")
@RequiredArgsConstructor
public class KbSplitController {

    private final KbSplitService splitService;
    private final KbSliceService sliceService;

    @Operation(summary = "上传并预览", description = "只解析结构、列出会拆成哪些份，不生成文件；level 不传则自动推荐")
    @PostMapping("/jobs")
    public ApiResponse<KbSplitJobVO> upload(
            @RequestPart("file") MultipartFile file,
            @Parameter(description = "文档标题；留空用文件名") @RequestParam(required = false) String title,
            @Parameter(description = "按第几层标题拆；不传自动推荐") @RequestParam(required = false) Integer level) {
        return ApiResponse.ok(splitService.upload(file, title, level));
    }

    @Operation(summary = "拆分任务列表",
            description = "人员一个条件同时匹配上传人 / 确认人 / 更新人；时间范围配 timeField 决定按哪个时间筛")
    @GetMapping("/jobs")
    public ApiResponse<PageVO<KbSplitJobVO>> list(
            @RequestParam(required = false) String keyword,
            @Parameter(description = "0 待确认 / 1 已拆分 / 2 已作废") @RequestParam(required = false) Integer status,
            @Parameter(description = "人员显示名") @RequestParam(required = false) String operator,
            @Parameter(description = "起始日期 yyyy-MM-dd") @RequestParam(required = false) String dateFrom,
            @Parameter(description = "截止日期 yyyy-MM-dd") @RequestParam(required = false) String dateTo,
            @Parameter(description = "按哪个时间筛：created / confirmed / updated") @RequestParam(required = false) String timeField,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(splitService.list(keyword, status, operator, dateFrom, dateTo, timeField, page, size));
    }

    @Operation(summary = "人员下拉", description = "上传人 / 确认人 / 更新人 去重后的名单")
    @GetMapping("/operators")
    public ApiResponse<List<String>> operators() {
        return ApiResponse.ok(splitService.operators());
    }

    @Operation(summary = "拆分详情", description = "带子文档清单与层级统计")
    @GetMapping("/jobs/{id}")
    public ApiResponse<KbSplitJobVO> detail(@PathVariable Long id) {
        return ApiResponse.ok(splitService.detail(id));
    }

    @Operation(summary = "换一种切法",
            description = "bookmark（PDF 书签）/ style（Word 标题样式）/ font（字号层级）/ numbering（正文编号）。"
                    + "候选清单整批重建，只允许确认前用")
    @PutMapping("/jobs/{id}/strategy")
    public ApiResponse<KbSplitJobVO> changeStrategy(
            @PathVariable Long id,
            @Parameter(description = "切法代号") @RequestParam String code,
            @Parameter(description = "按第几层拆；不传用这种切法推荐的那层") @RequestParam(required = false) Integer level) {
        return ApiResponse.ok(splitService.changeStrategy(id, code, level));
    }

    @Operation(summary = "换一层标题重扫", description = "同一种切法里换深浅；候选清单整批重建，只允许确认前用")
    @PutMapping("/jobs/{id}/level")
    public ApiResponse<KbSplitJobVO> changeLevel(@PathVariable Long id, @RequestParam Integer level) {
        return ApiResponse.ok(splitService.changeLevel(id, level));
    }

    @Operation(summary = "把这一份并进上一份",
            description = "自动切得不合意时就地改：区间并过去、份数减一，不用重新上传")
    @PutMapping("/jobs/{id}/docs/{docId}/merge-up")
    public ApiResponse<KbSplitJobVO> mergeUp(@PathVariable Long id, @PathVariable Long docId) {
        return ApiResponse.ok(splitService.mergeUp(id, docId));
    }

    @Operation(summary = "确认拆分",
            description = "按勾选的清单起后台任务生成子文件，接口立刻返回，任务状态变「生成中」，页面轮询进度")
    @PostMapping("/jobs/{id}/confirm")
    public ApiResponse<KbSplitJobVO> confirm(@PathVariable Long id,
                                             @RequestBody(required = false) KbSplitConfirmRequest req) {
        return ApiResponse.ok(splitService.confirm(id, req));
    }

    @Operation(summary = "生成失败后重试", description = "用原来确认过的清单重跑，不用重新上传和勾选")
    @PostMapping("/jobs/{id}/retry")
    public ApiResponse<KbSplitJobVO> retry(@PathVariable Long id) {
        return ApiResponse.ok(splitService.retry(id));
    }

    @Operation(summary = "重新生成一份子文档",
            description = "改了取结构或表格识别的规则之后，只重跑这一份验证，不用整本书重来")
    @PostMapping("/docs/{docId}/regenerate")
    public ApiResponse<Void> regenerate(@PathVariable Long docId) {
        splitService.regenerateDoc(docId);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "切片预览",
            description = "体检这份子文档 → 沿「标题 > 编号 > 段落 > 字数」降级链推荐一种切法 → "
                    + "按标题路径分组列出归属的知识库与分类。method 不传用推荐的那个")
    @GetMapping("/docs/{docId}/slice-plan")
    public ApiResponse<KbSlicePlanVO> slicePlan(
            @PathVariable Long docId,
            @Parameter(description = "切法：heading / numbering / paragraph / fixed") @RequestParam(required = false) String method,
            @Parameter(description = "单片上限字数，默认 800") @RequestParam(required = false) Integer maxChars,
            @Parameter(description = "相邻片重叠字数，默认 0") @RequestParam(required = false) Integer overlap) {
        return ApiResponse.ok(sliceService.plan(docId, method, maxChars, overlap));
    }

    @Operation(summary = "确认切片",
            description = "按选定切法真切并落库；子文档状态转「已切分待审核」。"
                    + "每组可指定关联已有分类、按标题新建分类，或整组不入库")
    @PostMapping("/docs/{docId}/slice")
    public ApiResponse<KbSlicePlanVO> slice(@PathVariable Long docId,
                                            @RequestBody(required = false) KbSliceRequest req) {
        return ApiResponse.ok(sliceService.execute(docId, req == null ? new KbSliceRequest() : req));
    }

    @Operation(summary = "作废", description = "确认前放弃这次拆分，候选清掉，原件留着可删除")
    @PostMapping("/jobs/{id}/cancel")
    public ApiResponse<Void> cancel(@PathVariable Long id) {
        splitService.cancel(id);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "删除", description = "原件、子文件、记录一起删")
    @DeleteMapping("/jobs/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        splitService.delete(id);
        return ApiResponse.ok(null);
    }
}
