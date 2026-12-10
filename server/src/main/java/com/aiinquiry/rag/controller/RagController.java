package com.aiinquiry.rag.controller;

import com.aiinquiry.common.ApiResponse;
import com.aiinquiry.kb.entity.KbSetting;
import com.aiinquiry.kb.service.KbSettingService;
import com.aiinquiry.rag.embed.EmbeddingProvider;
import com.aiinquiry.rag.embed.EmbeddingTokenizer;
import com.aiinquiry.rag.service.RagIndexService;
import com.aiinquiry.rag.service.RagRerankService;
import com.aiinquiry.rag.service.RagSearchService;
import com.aiinquiry.rag.sparse.Bm25Encoder;
import com.aiinquiry.rag.store.QdrantClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 向量化与检索。独立于 kb 包，只依赖它的表和设置 ——
 * 检索链路的生命周期和知识库维护不是一回事，混在一起以后换向量库会牵一发动全身。
 */
@Tag(name = "向量检索", description = "切片入向量库、双路召回调试")
@RestController
@RequestMapping("/api/rag")
@RequiredArgsConstructor
public class RagController {

    private final RagIndexService indexService;
    private final RagSearchService searchService;
    private final RagRerankService rerankService;
    private final QdrantClient qdrant;
    private final EmbeddingProvider provider;
    private final EmbeddingTokenizer tokenizer;
    private final Bm25Encoder bm25;
    private final KbSettingService settingService;

    @Operation(summary = "环境与索引状态", description = "模型、分词器、向量库、BM25 词表各自就绪没有")
    @GetMapping("/status")
    public ApiResponse<Map<String, Object>> status() {
        KbSetting st = settingService.get();
        QdrantClient.CollectionInfo info = qdrant.info();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("modelReady", provider.available());
        m.put("model", provider.name());
        m.put("dim", provider.dim());
        m.put("tokenizerReady", tokenizer.available());
        m.put("maxTokens", st.getEmbedMaxTokens());
        m.put("partChars", st.getEmbedChunkChars());
        m.put("vectorUrl", qdrant.baseUrl());
        m.put("collection", qdrant.collectionName());
        m.put("collectionDim", info == null ? null : info.dim());
        m.put("points", info == null ? 0 : info.points());
        m.put("bm25Docs", bm25.docCount());
        m.put("bm25Vocab", bm25.vocabSize());
        m.put("pending", indexService.pendingCount());
        return ApiResponse.ok(m);
    }

    @Operation(summary = "全量重建", description = "清空后重写全部「审核通过且启用」的切片。换模型、换切分参数时用")
    @PostMapping("/index")
    public ApiResponse<RagIndexService.Report> index() {
        return ApiResponse.ok(indexService.indexAll());
    }

    @Operation(summary = "一键入库", description = "只处理未入库的；已入库的一条都不动")
    @PostMapping("/index/pending")
    public ApiResponse<RagIndexService.Report> indexPending() {
        return ApiResponse.ok(indexService.indexPending());
    }

    @Operation(summary = "单条向量化", description = "改过正文重新审过的切片，单独重写它自己的向量")
    @PostMapping("/index/{chunkId}")
    public ApiResponse<RagIndexService.Report> indexOne(@PathVariable Long chunkId) {
        return ApiResponse.ok(indexService.indexOne(chunkId));
    }

    @Operation(summary = "清空向量库", description = "只清向量不动切片。换模型、要重算时用")
    @PostMapping("/clear")
    public ApiResponse<Void> clear() {
        indexService.clear();
        return ApiResponse.ok();
    }

    @Operation(summary = "召回 + 重排", description = "双路召回后先本地粗排（名次/实词命中/知识类型），再让模型精排；返回每条的打分依据")
    @GetMapping("/retrieve")
    public ApiResponse<RagRerankService.Result> retrieve(
            @Parameter(description = "患者原话") @RequestParam String query,
            @Parameter(description = "最终要几条，默认 5") @RequestParam(required = false) Integer topK,
            @Parameter(description = "召回取几条来粗排，默认 topK 的 4 倍") @RequestParam(required = false) Integer coarse,
            @Parameter(description = "false = 只做本地粗排，不调模型") @RequestParam(required = false) Boolean llm) {
        int k = topK == null ? 5 : topK;
        return ApiResponse.ok(rerankService.retrieve(query, k, coarse == null ? k * 4 : coarse,
                llm == null || llm));
    }

    @Operation(summary = "检索", description = "稠密 + BM25 双路召回，RRF 融合，按切片去重返回整片正文")
    @GetMapping("/search")
    public ApiResponse<RagSearchService.SearchResult> search(
            @Parameter(description = "检索词，可以是患者原话") @RequestParam String query,
            @Parameter(description = "返回条数，默认 10") @RequestParam(required = false) Integer topK,
            @Parameter(description = "只搜某类知识；0 或不传 = 不限") @RequestParam(required = false) Integer categoryId,
            @Parameter(description = "只搜某个疾病库") @RequestParam(required = false) Long baseId,
            @Parameter(description = "每路候选数，默认 30") @RequestParam(required = false) Integer perRoute) {
        return ApiResponse.ok(searchService.search(query, topK == null ? 10 : topK, categoryId, baseId, perRoute));
    }
}
