package com.aiinquiry.rag.service;

import com.aiinquiry.kb.entity.KbChunk;
import com.aiinquiry.kb.entity.KbSetting;
import com.aiinquiry.kb.mapper.KbChunkMapper;
import com.aiinquiry.kb.service.KbSettingService;
import com.aiinquiry.rag.embed.EmbeddingProvider;
import com.aiinquiry.rag.sparse.Bm25Encoder;
import com.aiinquiry.rag.store.QdrantClient;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 检索：一条患者原话 → 若干条教材片段 + 名次来源。
 *
 * <p><b>三步</b>：查询改写（这里只加 bge 的检索前缀，不做口语改写）→ 双路召回
 * （稠密 + BM25）→ RRF 融合。融合后按 {@code chunkId} 去重，返回整片正文。
 *
 * <p><b>为什么不在这里做「下一步动作」</b>：RAG 只负责「找到依据」。
 * 「依据怎么变成下一步问什么」属于意图层和问诊引擎，混进来会让两边都改不动。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagSearchService {

    /** 每路先取这么多候选，再融合出 topK。取 3~5 倍是常用做法：融合要的是「有可能对的池子」 */
    private static final int DEFAULT_PER_ROUTE = 30;

    private final KbChunkMapper chunkMapper;
    private final com.aiinquiry.kb.mapper.KbCategoryMapper categoryMapper;
    private final com.aiinquiry.kb.mapper.KbBaseMapper baseMapper;
    private final KbSettingService settingService;
    private final EmbeddingProvider provider;
    private final Bm25Encoder bm25;
    private final QdrantClient qdrant;

    /**
     * @param query      患者原话或检索词
     * @param topK       最终返回条数
     * @param categoryId 只搜某个知识类型，null 不限。传什么由调用方决定 ——
     *                   「问诊断就别搜调护」这种判断属于意图层，不在这里写死
     * @param baseId     只搜某个疾病库，null 不限
     * @param perRoute   每路候选数，null 用默认 30
     */
    public SearchResult search(String query, int topK, Integer categoryId, Long baseId, Integer perRoute) {
        return search(query, topK, categoryId, baseId == null ? null : List.of(baseId), perRoute);
    }

    /**
     * @param baseIds 只搜这几个病库，null / 空 = 不限。多个时用 {@code match.any}，
     *                这是「命中部位后收窄检索范围」的落点 —— 部位关联的病通常有十几个
     */
    public SearchResult search(String query, int topK, Integer categoryId, List<Long> baseIds, Integer perRoute) {
        if (!StringUtils.hasText(query)) {
            throw new IllegalArgumentException("检索内容不能为空");
        }
        if (!provider.available()) {
            throw new IllegalStateException("向量模型未就绪，无法检索");
        }
        long t0 = System.currentTimeMillis();
        int k = topK <= 0 ? 10 : Math.min(topK, 50);
        int per = perRoute == null || perRoute <= 0 ? DEFAULT_PER_ROUTE : Math.min(perRoute, 100);

        KbSetting st = settingService.get();
        // bge 的检索侧前缀：官方说明「查询加前缀、文档不加」，两边都加反而掉分
        String prefix = st.getEmbeddingPrefix() == null ? "" : st.getEmbeddingPrefix();
        float[] dense = provider.embed(prefix + query);
        Bm25Encoder.SparseVec sparse = bm25.encodeQuery(query);
        Map<String, Object> filter = buildFilter(categoryId, baseIds);

        boolean bm25Ready = bm25.ready() && !sparse.isEmpty();
        List<QdrantClient.Hit> fused;
        List<QdrantClient.Hit> denseOnly;
        List<QdrantClient.Hit> bm25Only;
        if (bm25Ready) {
            fused = qdrant.search(dense, sparse, per, k, filter);
            denseOnly = qdrant.searchSingle("dense", dense, sparse, per, filter);
            bm25Only = qdrant.searchSingle("bm25", dense, sparse, per, filter);
        } else {
            // BM25 还没建（没跑过向量化）或查询里没有一个词进得了词表：
            // 强行传空稀疏向量会让 Qdrant 报错，这里直接退回单路，并在结果里标出来
            fused = qdrant.search(dense, null, per, k, filter);
            denseOnly = fused;
            bm25Only = List.of();
        }

        // 先按 chunkId 去重（同一片的多段只留名次最好的一段），再取前 k 条
        Map<Long, QdrantClient.Hit> best = new LinkedHashMap<>();
        for (QdrantClient.Hit h : fused) {
            long chunkId = asLong(h.payload().get("chunkId"), -1);
            if (chunkId < 0) {
                continue;
            }
            best.merge(chunkId, h, (a, b) -> a.score() >= b.score() ? a : b);
        }
        List<Long> ids = new ArrayList<>(best.keySet());
        Map<Long, Integer> denseRank = ranks(denseOnly);
        Map<Long, Integer> bm25Rank = ranks(bm25Only);
        Map<Long, KbChunk> chunks = loadChunks(ids);
        Map<Integer, String> catNames = categoryNames(chunks.values());
        Map<Long, String> baseNames = baseNames(chunks.values());

        List<Item> items = new ArrayList<>();
        for (int i = 0; i < ids.size() && items.size() < k; i++) {
            long chunkId = ids.get(i);
            QdrantClient.Hit h = best.get(chunkId);
            KbChunk c = chunks.get(chunkId);
            if (c == null) {
                continue;   // 向量库里有、切片表里没有 = 孤儿点，跳过并留给清理
            }
            items.add(toItem(h, c, catNames, baseNames, denseRank.get(chunkId), bm25Rank.get(chunkId)));
        }

        long ms = System.currentTimeMillis() - t0;
        return new SearchResult(query, bm25Ready, bm25.matchTerms(query), per, k, items,
                toItems(denseOnly, catNames, baseNames, k), toItems(bm25Only, catNames, baseNames, k), ms);
    }

    /** 点 id = chunkId*1000 + part，可以直接反推，不必再查一次 payload */
    private static long chunkIdOf(long pointId) {
        return pointId / 1000;
    }

    private Map<Long, Integer> ranks(List<QdrantClient.Hit> hits) {
        Map<Long, Integer> m = new HashMap<>();
        for (int i = 0; i < hits.size(); i++) {
            m.putIfAbsent(chunkIdOf(hits.get(i).id()), i + 1);
        }
        return m;
    }

    private Map<Long, KbChunk> loadChunks(List<Long> ids) {
        Map<Long, KbChunk> m = new HashMap<>();
        if (ids.isEmpty()) {
            return m;
        }
        for (KbChunk c : chunkMapper.selectBatchIds(ids)) {
            m.put(c.getId(), c);
        }
        return m;
    }

    private List<Item> toItems(List<QdrantClient.Hit> hits, Map<Integer, String> catNames,
                               Map<Long, String> baseNames, int limit) {
        List<Item> out = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (QdrantClient.Hit h : hits) {
            long chunkId = chunkIdOf(h.id());
            if (!seen.add(chunkId)) {
                continue;
            }
            KbChunk c = chunkMapper.selectById(chunkId);
            if (c == null) {
                continue;
            }
            out.add(toItem(h, c, catNames, baseNames, null, null));
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    /** 分类名只在展示时用，payload 里不存 —— 存了改分类名就得重建全部向量 */
    private Map<Integer, String> categoryNames(java.util.Collection<KbChunk> chunks) {
        List<Integer> ids = chunks.stream()
                .map(KbChunk::getCategoryId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        Map<Integer, String> m = new HashMap<>();
        if (ids.isEmpty()) {
            return m;
        }
        categoryMapper.selectBatchIds(ids).forEach(c -> m.put(c.getId(), c.getName()));
        return m;
    }

    /** 病名同理：只在展示和重排聚合时用，不进 payload */
    private Map<Long, String> baseNames(java.util.Collection<KbChunk> chunks) {
        List<Long> ids = chunks.stream()
                .map(KbChunk::getBaseId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, String> m = new HashMap<>();
        if (ids.isEmpty()) {
            return m;
        }
        baseMapper.selectBatchIds(ids).forEach(b -> m.put(b.getId().longValue(), b.getName()));
        return m;
    }

    private static Item toItem(QdrantClient.Hit h, KbChunk c, Map<Integer, String> catNames,
                               Map<Long, String> baseNames,
                               Integer denseRank, Integer bm25Rank) {
        Object text = h.payload().get("text");
        return new Item(
                c.getId(),
                (int) asLong(h.payload().get("part"), 0),
                (int) asLong(h.payload().get("partTotal"), 1),
                h.score(),
                denseRank,
                bm25Rank,
                c.getTitle(),
                c.getSectionPath(),
                c.getCategoryId(),
                c.getCategoryId() == null ? null : catNames.get(c.getCategoryId()),
                c.getBaseId(),
                c.getBaseId() == null ? null : baseNames.get(c.getBaseId()),
                text == null ? null : text.toString(),
                c.getContent(),
                c.getCharCount());
    }

    /** 只按「审核通过 + 启用」检索：库里的向量都是这么来的，但过滤一遍更保险 */
    private static Map<String, Object> buildFilter(Integer categoryId, List<Long> baseIds) {
        List<Map<String, Object>> must = new ArrayList<>();
        must.add(Map.of("key", "auditStatus", "match", Map.of("value", 1)));
        if (categoryId != null && categoryId > 0) {
            must.add(Map.of("key", "categoryId", "match", Map.of("value", categoryId)));
        }
        if (baseIds != null) {
            List<Long> clean = baseIds.stream()
                    .filter(java.util.Objects::nonNull)
                    .filter(x -> x > 0)
                    .distinct()
                    .toList();
            if (clean.size() == 1) {
                must.add(Map.of("key", "baseId", "match", Map.of("value", clean.get(0))));
            } else if (clean.size() > 1) {
                // Qdrant 的「命中任一」；写成多个 must 会变成「同时属于所有病」，恒为空
                must.add(Map.of("key", "baseId", "match", Map.of("any", clean)));
            }
        }
        return must.isEmpty() ? Map.of() : Map.of("must", must);
    }

    private static long asLong(Object o, long def) {
        if (o instanceof Number n) {
            return n.longValue();
        }
        if (o instanceof String s) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ignored) {
                return def;
            }
        }
        return def;
    }

    /**
     * 一条召回结果。
     *
     * @param partText 命中的那一段（可能只是整片的一部分）
     * @param fullText 整片正文（给下游和界面看的是这个）
     * @param denseRank 稠密那一路的名次，null 表示没捞到
     * @param bm25Rank  关键词那一路的名次，null 表示没捞到
     */
    public record Item(long chunkId, int part, int partTotal, double score,
                       Integer denseRank, Integer bm25Rank,
                       String title, String sectionPath, Integer categoryId, String categoryName,
                       Long baseId, String baseName,
                       String partText, String fullText, Integer charCount) {
    }

    /**
     * @param bm25Used    关键词那一路这次有没有真的参与（false 表示只有稠密在跑）
     * @param matchedTerms 查询里哪些词元进了词表 —— 为空说明关键词路不可能命中
     */
    public record SearchResult(String query, boolean bm25Used, List<String> matchedTerms,
                               int perRoute, int topK, List<Item> items,
                               List<Item> denseOnly, List<Item> bm25Only, long elapsedMs) {
    }
}
