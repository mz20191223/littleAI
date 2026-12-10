package com.aiinquiry.kb.controller;

import com.aiinquiry.common.ApiResponse;
import com.aiinquiry.common.PageVO;
import com.aiinquiry.kb.dto.KbBaseVO;
import com.aiinquiry.kb.dto.KbCategorySaveRequest;
import com.aiinquiry.kb.dto.KbCategoryVO;
import com.aiinquiry.kb.dto.KbChunkAuditRequest;
import com.aiinquiry.kb.dto.KbChunkAuditSummaryVO;
import com.aiinquiry.kb.dto.KbChunkQuery;
import com.aiinquiry.kb.dto.KbChunkSaveRequest;
import com.aiinquiry.kb.dto.KbChunkVO;
import com.aiinquiry.kb.dto.KbCommitRequest;
import com.aiinquiry.kb.dto.KbDocVO;
import com.aiinquiry.kb.dto.KbParseVO;
import com.aiinquiry.kb.entity.KbSetting;
import com.aiinquiry.kb.service.KbBaseService;
import com.aiinquiry.kb.service.KbCategoryService;
import com.aiinquiry.kb.service.KbChunkService;
import com.aiinquiry.kb.service.KbDocService;
import com.aiinquiry.kb.service.KbSettingService;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@Tag(name = "知识库", description = "上传文档 → 按分类规则切分 → 人工核对 → 入库。切片是后续检索和溯源的最小单位。")
@RestController
@RequestMapping("/api/kb")
@RequiredArgsConstructor
public class KbController {

    private final KbCategoryService categoryService;
    private final KbDocService docService;
    private final KbChunkService chunkService;
    private final KbSettingService settingService;
    private final KbBaseService baseService;

    // ---------------------------------------------------------------- 知识库（疾病库）

    @Operation(summary = "知识库列表", description = "一个疾病一个库；切分时按「第X节 病名」自动建，也可手工建")
    @GetMapping("/bases")
    public ApiResponse<List<KbBaseVO>> listBases(
            @Parameter(description = "关键词") @RequestParam(required = false) String keyword,
            @Parameter(description = "1 启用 / 0 停用") @RequestParam(required = false) Integer status) {
        return ApiResponse.ok(baseService.list(keyword, status));
    }

    @Operation(summary = "启用/停用知识库", description = "停用后整库检索不到，数据还在，可一键恢复")
    @PutMapping("/bases/{id}/status")
    public ApiResponse<Void> setBaseStatus(@PathVariable Integer id,
                                          @RequestParam Integer status) {
        baseService.setStatus(id, status);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "删除知识库", description = "库里有切片时拒绝删除，先清空切片或停用")
    @DeleteMapping("/bases/{id}")
    public ApiResponse<Void> deleteBase(@PathVariable Integer id) {
        baseService.delete(id);
        return ApiResponse.ok(null);
    }

    // ---------------------------------------------------------------- 分类

    @Operation(summary = "分类列表", description = "带每个分类已有的切片数；正则写错的会标出来")
    @GetMapping("/categories")
    public ApiResponse<PageVO<KbCategoryVO>> listCategories(
            @Parameter(description = "关键词") @RequestParam(required = false) String keyword,
            @Parameter(description = "1 启用 / 0 停用") @RequestParam(required = false) Integer status) {
        return ApiResponse.ok(categoryService.list(keyword, status));
    }

    @Operation(summary = "分类下拉", description = "只返回启用的")
    @GetMapping("/categories/options")
    public ApiResponse<List<KbCategoryVO>> categoryOptions() {
        return ApiResponse.ok(categoryService.options());
    }

    @Operation(summary = "新增分类")
    @PostMapping("/categories")
    public ApiResponse<KbCategoryVO> createCategory(@Valid @RequestBody KbCategorySaveRequest req) {
        return ApiResponse.ok(categoryService.create(req));
    }

    @Operation(summary = "编辑分类", description = "正则写错会直接拒绝保存，不静默降级")
    @PutMapping("/categories/{id}")
    public ApiResponse<KbCategoryVO> updateCategory(@PathVariable Integer id,
                                                    @Valid @RequestBody KbCategorySaveRequest req) {
        return ApiResponse.ok(categoryService.update(id, req));
    }

    @Operation(summary = "删除分类", description = "分类下还有切片时不允许删除")
    @DeleteMapping("/categories/{id}")
    public ApiResponse<Void> deleteCategory(@PathVariable Integer id) {
        categoryService.delete(id);
        return ApiResponse.ok();
    }

    // ---------------------------------------------------------------- 文档

    @Operation(summary = "上传并解析（第一步）",
            description = "只解析和预演切分，不写切片。返回按分类分组的预览，确认后再调「提交切片」。")
    @PostMapping("/docs/parse")
    public ApiResponse<KbParseVO> parse(
            @RequestPart("file") MultipartFile file,
            @Parameter(description = "文档标题；留空用文件名") @RequestParam(required = false) String title,
            @Parameter(description = "参与切分的分类ID，可传多个；不传则用全部启用分类预演")
            @RequestParam(required = false) List<Integer> categoryIds) {
        return ApiResponse.ok(docService.parse(file, title, categoryIds));
    }

    @Operation(summary = "提交切片（第二步）", description = "按选定的分类重新切一遍并入库；重复提交会覆盖旧切片")
    @PostMapping("/docs/{id}/chunk")
    public ApiResponse<KbDocVO> commit(@PathVariable Long id,
                                       @RequestBody(required = false) KbCommitRequest req) {
        return ApiResponse.ok(docService.commit(id, req));
    }

    @Operation(summary = "文档列表")
    @GetMapping("/docs")
    public ApiResponse<PageVO<KbDocVO>> listDocs(
            @Parameter(description = "关键词") @RequestParam(required = false) String keyword,
            @Parameter(description = "0 待切 / 1 已切 / 2 失败") @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(docService.list(keyword, status, page, size));
    }

    @Operation(summary = "重新解析文档", description = "换过分类规则后，用同一份文件重新预演一次")
    @PostMapping("/docs/{id}/reparse")
    public ApiResponse<KbParseVO> reparse(@PathVariable Long id) {
        return ApiResponse.ok(docService.reparse(id));
    }

    @Operation(summary = "删除文档", description = "该文档切出的切片会一起删掉")
    @DeleteMapping("/docs/{id}")
    public ApiResponse<Void> deleteDoc(@PathVariable Long id) {
        docService.delete(id);
        return ApiResponse.ok();
    }

    // ---------------------------------------------------------------- 切片

    @Operation(summary = "切片列表",
            description = "categoryId 传 0 表示只看未分类；baseId 限定某个知识库；"
                    + "人员与时间都是「维度 + 值」两段式（personField / person、timeField / dateFrom、dateTo）")
    @GetMapping("/chunks")
    public ApiResponse<PageVO<KbChunkVO>> listChunks(KbChunkQuery query) {
        return ApiResponse.ok(chunkService.list(query));
    }

    @Operation(summary = "人员下拉", description = "后台全部启用用户；切片存的是显示名快照，所以按名字筛")
    @GetMapping("/chunks/people")
    public ApiResponse<List<Map<String, Object>>> chunkPeople() {
        return ApiResponse.ok(chunkService.people());
    }

    @Operation(summary = "审核单条切片", description = "auditStatus：1 通过 / 2 驳回，不传按通过")
    @PutMapping("/chunks/{id}/audit")
    public ApiResponse<Void> auditChunk(@PathVariable Long id,
                                        @RequestParam(required = false) Integer auditStatus,
                                        @RequestParam(required = false) String remark) {
        chunkService.audit(List.of(id), auditStatus, remark);
        return ApiResponse.ok();
    }

    @Operation(summary = "批量审核切片", description = "返回真正改动了的条数，不存在的 ID 会被忽略")
    @PostMapping("/chunks/audit")
    public ApiResponse<Integer> auditChunks(@RequestBody KbChunkAuditRequest req) {
        return ApiResponse.ok(chunkService.audit(req.getIds(), req.getAuditStatus(), req.getRemark()));
    }

    @Operation(summary = "一键通过全部待审核",
            description = "按 docId / baseId / categoryId 圈范围，都不传就是全库；只动待审核的，已驳回的不碰")
    @PostMapping("/chunks/audit-pending")
    public ApiResponse<Integer> auditPending(@RequestBody(required = false) KbChunkAuditRequest req) {
        return ApiResponse.ok(chunkService.auditPending(req == null ? new KbChunkAuditRequest() : req));
    }

    @Operation(summary = "审核进度", description = "待审核 / 通过 / 驳回 / 合计，顶部标签页的数字")
    @GetMapping("/chunks/audit-summary")
    public ApiResponse<KbChunkAuditSummaryVO> auditSummary(
            @RequestParam(required = false) Long docId,
            @RequestParam(required = false) Long baseId,
            @RequestParam(required = false) Integer categoryId) {
        return ApiResponse.ok(chunkService.auditSummary(docId, baseId, categoryId));
    }

    @Operation(summary = "切片详情")
    @GetMapping("/chunks/{id}")
    public ApiResponse<KbChunkVO> chunkDetail(@PathVariable Long id) {
        return ApiResponse.ok(chunkService.detail(id));
    }

    @Operation(summary = "编辑切片", description = "只改内容和归属，不触发重切")
    @PutMapping("/chunks/{id}")
    public ApiResponse<KbChunkVO> updateChunk(@PathVariable Long id,
                                              @Valid @RequestBody KbChunkSaveRequest req) {
        return ApiResponse.ok(chunkService.update(id, req));
    }

    @Operation(summary = "启用 / 停用切片", description = "停用的切片不参与检索")
    @PutMapping("/chunks/{id}/status")
    public ApiResponse<Void> setChunkStatus(@PathVariable Long id, @RequestParam Integer status) {
        chunkService.setStatus(id, status);
        return ApiResponse.ok();
    }

    @Operation(summary = "删除切片")
    @DeleteMapping("/chunks/{id}")
    public ApiResponse<Void> deleteChunk(@PathVariable Long id) {
        chunkService.delete(id);
        return ApiResponse.ok();
    }

    // ---------------------------------------------------------------- 设置

    @Operation(summary = "知识库设置", description = "切片长度 / 重叠 / 向量模型 / 向量库类型")
    @GetMapping("/setting")
    public ApiResponse<KbSetting> getSetting() {
        return ApiResponse.ok(settingService.get());
    }

    @Operation(summary = "保存知识库设置",
            description = "改切片长度会让已有切片过时（需重切）；改向量模型只需重算向量，切片不动")
    @PutMapping("/setting")
    public ApiResponse<KbSetting> saveSetting(@RequestBody KbSetting req) {
        return ApiResponse.ok(settingService.save(req));
    }
}
