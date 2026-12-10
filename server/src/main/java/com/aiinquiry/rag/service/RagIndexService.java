package com.aiinquiry.rag.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.common.auth.AdminContext;
import com.aiinquiry.kb.entity.KbChunk;
import com.aiinquiry.kb.entity.KbSetting;
import com.aiinquiry.kb.mapper.KbChunkMapper;
import com.aiinquiry.kb.service.KbSettingService;
import com.aiinquiry.kb.support.KbSplitter;
import com.aiinquiry.rag.embed.EmbeddingProvider;
import com.aiinquiry.rag.embed.EmbeddingTokenizer;
import com.aiinquiry.rag.embed.OnnxEmbeddingProvider;
import com.aiinquiry.rag.sparse.Bm25Encoder;
import com.aiinquiry.rag.store.QdrantClient;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把审核通过的切片写进向量库。
 *
 * <p><b>入库条件是「审核通过 + 启用」</b>，不是「切片存在」。机器切的正文没有人工过目
 * 就进检索池，等于把 OCR 错误直接变成回答依据；停用的切片也不该被检索到。
 *
 * <p><b>片内续切只发生在向量层，不改业务表</b>：模型上限 510 token，而切片上限是
 * 800 字。超过的片子在写向量时被切成几段，每段一条向量，payload 里都带同一个
 * {@code chunkId}。检索命中任何一段，返回给下游的都是整片正文（small-to-big）。
 * 这样已经审过的切片不用为了迁就模型重切重审。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagIndexService {

    private final KbChunkMapper chunkMapper;
    private final com.aiinquiry.kb.mapper.KbCategoryMapper categoryMapper;
    private final KbSettingService settingService;
    private final OnnxEmbeddingProvider provider;
    private final EmbeddingTokenizer tokenizer;
    private final Bm25Encoder bm25;
    private final QdrantClient qdrant;

    /** 一次写入多少点。23 条切片一片一段，实际一批就完事，留批量是为了以后进书 */
    private static final int BATCH = 32;

    /**
     * 全量重建。
     *
     * <p>顺序不能换：<b>先算 BM25 全库统计，再算向量</b>。IDF 依赖「这个词出现在几篇
     * 文档里」，而文档集合就是全部待入库切片 —— 先入库后统计的话，先写进去的那批
     * 用的是空词表，权重全为零，关键词这一路等于不存在。
     */
    public Report indexAll() {
        long t0 = System.currentTimeMillis();
        KbSetting st = settingService.get();
        requireReady();

        List<KbChunk> chunks = approved();
        if (chunks.isEmpty()) {
            throw BizException.badRequest("没有「已审核通过且启用」的切片，先审一批再入库");
        }

        bm25.fit(chunks.stream().map(KbChunk::getContent).toList());
        ensureCollection();
        // 全量重建 = 以当前审核结果为准。先把旧点清空，否则删掉/停用的切片会留下
        // 孤儿点，继续被召回 —— 这是「重建」和「补写」最本质的区别
        qdrant.clearAll();

        Report r = write(chunks, st, t0);
        log.info("全量入库完成：{} 片 / {} 段，用时 {}ms", r.total(), r.parts(), r.elapsedMs());
        return r;
    }

    /**
     * 只补未入库的。
     *
     * <p>「一键入库」按用户口径只作用于未入库的切片：已入库的一条都不动。
     * 这样重复点不会白算一遍向量，也不会因为重算把已经验过效果的那批向量换掉。
     *
     * <p>BM25 统计仍然用全库切片重建 —— IDF 是「这个词出现在多少篇文档里」，
     * 只统计待入库的那几条会让权重算错，检索时长短颠倒。
     */
    public Report indexPending() {
        long t0 = System.currentTimeMillis();
        KbSetting st = settingService.get();
        requireReady();

        List<KbChunk> all = approved();
        if (all.isEmpty()) {
            throw BizException.badRequest("没有「已审核通过且启用」的切片，先审一批再入库");
        }
        bm25.fit(all.stream().map(KbChunk::getContent).toList());
        ensureCollection();

        List<KbChunk> pending = all.stream().filter(this::needsEmbed).toList();
        if (pending.isEmpty()) {
            return new Report(0, 0, 0, (int) qdrant.count(), bm25.vocabSize(),
                    System.currentTimeMillis() - t0, List.of());
        }
        Report r = write(pending, st, t0);
        log.info("补写入库完成：{} 片 / {} 段，用时 {}ms", r.total(), r.parts(), r.elapsedMs());
        return r;
    }

    /** 单条重写。改过正文的切片重新入库时走这里，不用全量重建 */
    public Report indexOne(Long chunkId) {
        KbSetting st = settingService.get();
        requireReady();
        KbChunk c = chunkMapper.selectById(chunkId);
        if (c == null) {
            throw BizException.badRequest("切片不存在：" + chunkId);
        }
        if (c.getAuditStatus() == null || c.getAuditStatus() != 1 || c.getStatus() == null || c.getStatus() != 1) {
            throw BizException.badRequest("这条还没审核通过或已停用，不进向量库");
        }
        ensureCollection();
        // 旧的点先删：续切段数可能变少，不删会留着一半旧内容的孤儿点
        qdrant.deleteByChunkId(chunkId);
        List<QdrantClient.Point> buf = new ArrayList<>();
        int parts = writePoints(c, st.getEmbedMaxTokens(), st.getEmbedChunkChars(), buf);
        qdrant.upsert(buf);
        markEmbedded(c, parts, provider.name());
        return new Report(1, 1, parts, (int) qdrant.count(), bm25.vocabSize(), 0, List.of());
    }

    /** 清空向量库（不动切片表）。换模型、要重算时用 */
    public void clear() {
        qdrant.clearAll();
        chunkMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<KbChunk>()
                .set(KbChunk::getEmbedStatus, 0)
                .set(KbChunk::getEmbedParts, 0)
                .set(KbChunk::getEmbeddedAt, null)
                .set(KbChunk::getEmbedBy, null)
                .isNotNull(KbChunk::getId));
    }

    /** 删切片或重切时，把它的向量一并清掉 */
    public void deleteVectors(Long chunkId) {
        qdrant.deleteByChunkId(chunkId);
    }

    // ------------------------------------------------------------------ 内部

    /** 能进检索池的切片：审核通过 + 启用 */
    /**
     * 「审核通过 + 启用 + 所属分类参与检索」的切片。
     *
     * <p>第三条是为部位词表这一类「只给引擎读的配置」留的：它们的条目同样要
     * {@code audit_status=1} 才读得到，但一旦被向量化，「搜脚」时就会以最高
     * 相似度命中词表自己，把知识库检索污染成回音壁。
     *
     * <p>写成 {@code IS NULL OR NOT IN}：SQL 里 {@code category_id NOT IN (…)}
     * 碰到 NULL 会返回 NULL（不成立），未分类的切片会被整批漏掉。
     */
    private List<KbChunk> approved() {
        List<Integer> excluded = excludedCategoryIds();
        LambdaQueryWrapper<KbChunk> q = new LambdaQueryWrapper<KbChunk>()
                .eq(KbChunk::getAuditStatus, 1)
                .eq(KbChunk::getStatus, 1);
        if (!excluded.isEmpty()) {
            q.and(w -> w.isNull(KbChunk::getCategoryId)
                    .or().notIn(KbChunk::getCategoryId, excluded));
        }
        q.orderByAsc(KbChunk::getId);
        return chunkMapper.selectList(q);
    }

    /** {@code indexed=0} 的分类 id；没建这一列的环境返回空，行为与改之前一致 */
    private List<Integer> excludedCategoryIds() {
        try {
            return categoryMapper.selectList(new LambdaQueryWrapper<com.aiinquiry.kb.entity.KbCategory>()
                            .eq(com.aiinquiry.kb.entity.KbCategory::getIndexed, 0))
                    .stream().map(com.aiinquiry.kb.entity.KbCategory::getId).toList();
        } catch (Exception e) {
            log.warn("读 kb_category.indexed 失败，本次按「全部参与检索」处理：{}", e.getMessage());
            return List.of();
        }
    }

    /** 是否还没入库。失败（2）也算没入库 —— 界面要给「重试入库」按钮 */
    private boolean needsEmbed(KbChunk c) {
        return c.getEmbedStatus() == null || c.getEmbedStatus() != 1;
    }

    /** 还没入库的条数，给界面上的「一键入库」标数 */
    public int pendingCount() {
        return (int) approved().stream().filter(this::needsEmbed).count();
    }

    private Report write(List<KbChunk> chunks, KbSetting st, long t0) {
        int maxTokens = st.getEmbedMaxTokens() == null ? EmbeddingTokenizer.MAX_TOKENS : st.getEmbedMaxTokens();
        int partChars = st.getEmbedChunkChars() == null ? 450 : st.getEmbedChunkChars();

        List<QdrantClient.Point> buffer = new ArrayList<>();
        int totalParts = 0;
        List<String> errors = new ArrayList<>();
        for (KbChunk c : chunks) {
            try {
                int parts = writePoints(c, maxTokens, partChars, buffer);
                totalParts += parts;
                markEmbedded(c, parts, provider.name());
                if (buffer.size() >= BATCH) {
                    qdrant.upsert(buffer);
                    buffer.clear();
                }
            } catch (Exception e) {
                errors.add("#" + c.getId() + " " + e.getMessage());
                markFailed(c, e.getMessage());
            }
        }
        if (!buffer.isEmpty()) {
            qdrant.upsert(buffer);
        }
        return new Report(chunks.size(), chunks.size() - errors.size(), totalParts,
                (int) qdrant.count(), bm25.vocabSize(), System.currentTimeMillis() - t0, errors);
    }

    /**
     * 写一条切片的所有段，返回段数。
     *
     * <p>分段判据用 <b>token</b> 不用字数：token 才是模型真正的输入长度，
     * 字数只是界面上的近似。没算过 token 的老数据在这里补算一次。
     */
    private int writePoints(KbChunk c, int maxTokens, int partChars,
                            List<QdrantClient.Point> out) {
        String content = c.getContent() == null ? "" : c.getContent();
        if (content.isBlank()) {
            throw new IllegalStateException("正文为空");
        }
        int tokens = c.getTokenCount() == null ? tokenizer.count(content).tokens() : c.getTokenCount();
        int limit = maxTokens <= 0 ? EmbeddingTokenizer.MAX_TOKENS : maxTokens;
        List<String> parts = tokens <= limit
                ? List.of(content)
                : KbSplitter.splitByLength(content, partChars <= 0 ? 450 : partChars);

        int total = parts.size();
        for (int i = 0; i < total; i++) {
            String text = parts.get(i);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("chunkId", c.getId());
            payload.put("part", i);
            payload.put("partTotal", total);
            payload.put("text", text);
            payload.put("title", c.getTitle());
            payload.put("section", c.getSectionPath());
            payload.put("categoryId", c.getCategoryId());
            payload.put("baseId", c.getBaseId());
            payload.put("auditStatus", c.getAuditStatus());
            payload.put("model", provider.name());
            out.add(new QdrantClient.Point(
                    c.getId() * 1000 + i,   // 一片最多 999 段，够用且能从点 id 反推切片
                    provider.embed(text),
                    bm25.encodeDoc(text),
                    payload));
        }
        return total;
    }

    private void requireReady() {
        if (!provider.available()) {
            throw BizException.badRequest("向量模型未就绪：检查服务器上 ai.embedding.dir 与 model_quantized.onnx");
        }
        if (!qdrant.ping()) {
            throw BizException.badRequest("连不上向量库 " + qdrant.baseUrl() + "，先确认 qdrant 服务在跑");
        }
    }

    /** 维度不一致就重建。Qdrant 不支持改维度，硬写会报错，不如提前对齐 */
    private void ensureCollection() {
        QdrantClient.CollectionInfo info = qdrant.info();
        int dim = provider.dim();
        if (info == null) {
            qdrant.recreate(dim);
            return;
        }
        if (info.dim() != dim) {
            log.warn("集合维度 {} 与模型 {} 不一致，重建集合（旧向量全部作废）", info.dim(), dim);
            qdrant.recreate(dim);
        }
    }

    private void markEmbedded(KbChunk c, int parts, String model) {
        // 用 UpdateWrapper 而不是 updateById：后者默认跳过 null 字段，
        // 上一次失败留下的 embed_error 会一直挂在一条已成功的切片上
        chunkMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<KbChunk>()
                .eq(KbChunk::getId, c.getId())
                .set(KbChunk::getEmbedStatus, 1)
                .set(KbChunk::getEmbedParts, parts)
                .set(KbChunk::getEmbedModel, model)
                .set(KbChunk::getEmbedError, null)
                .set(KbChunk::getEmbeddedAt, LocalDateTime.now())
                .set(KbChunk::getEmbedBy, AdminContext.displayName()));
    }

    private void markFailed(KbChunk c, String msg) {
        chunkMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<KbChunk>()
                .eq(KbChunk::getId, c.getId())
                .set(KbChunk::getEmbedStatus, 2)
                .set(KbChunk::getEmbedError, msg == null ? "未知错误" : msg.substring(0, Math.min(msg.length(), 280)))
                .set(KbChunk::getEmbeddedAt, LocalDateTime.now()));
    }

    /**
     * @param total   参与入库的切片数
     * @param indexed 成功条数
     * @param parts   生成的向量段总数
     * @param points  向量库里现有的点数
     * @param vocab   BM25 词表大小
     * @param errors  失败明细（切片级）
     */
    public record Report(int total, int indexed, int parts, int points, int vocab, long elapsedMs,
                         List<String> errors) {
    }
}
