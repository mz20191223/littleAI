package com.aiinquiry.kb.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.kb.entity.KbSetting;
import com.aiinquiry.kb.mapper.KbSettingMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 知识库设置。只有一行，读的时候缺就补一行默认值，不让调用方处理 null。
 *
 * <p>这里的三个值分成两档，界面上必须分开提示，否则用户会以为改设置要重切：
 * <ul>
 *   <li>改 chunk* → 已有切片需要重切</li>
 *   <li>改 embedding* / vector* → 向量需要重算，切片不动</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class KbSettingService {

    private static final int DEFAULT_ID = 1;

    private final KbSettingMapper mapper;

    public KbSetting get() {
        KbSetting s = mapper.selectById(DEFAULT_ID);
        if (s != null) {
            return s;
        }
        KbSetting def = new KbSetting();
        def.setId(DEFAULT_ID);
        def.setEmbeddingModel("BAAI/bge-small-zh-v1.5");
        def.setEmbeddingDim(512);
        def.setChunkMaxChars(800);
        def.setChunkMinChars(60);
        def.setChunkOverlap(0);
        def.setVectorStore("none");
        mapper.insert(def);
        return def;
    }

    @Transactional
    public KbSetting save(KbSetting req) {
        KbSetting cur = get();

        String model = trimTo(req.getEmbeddingModel(), cur.getEmbeddingModel());
        Integer dim = req.getEmbeddingDim() == null ? cur.getEmbeddingDim() : req.getEmbeddingDim();
        Integer max = req.getChunkMaxChars() == null ? cur.getChunkMaxChars() : req.getChunkMaxChars();
        Integer min = req.getChunkMinChars() == null ? cur.getChunkMinChars() : req.getChunkMinChars();
        Integer overlap = req.getChunkOverlap() == null ? cur.getChunkOverlap() : req.getChunkOverlap();
        String store = trimTo(req.getVectorStore(), cur.getVectorStore());

        if (dim < 64 || dim > 8192) {
            throw BizException.badRequest("向量维度要在 64–8192 之间，填的是 " + dim);
        }
        if (max < 200 || max > 6000) {
            throw BizException.badRequest("单片上限要在 200–6000 字之间。超过 6000 字，多数中文向量模型读不完，"
                    + "超出的部分等于没进索引");
        }
        if (min < 10 || min > max / 2) {
            throw BizException.badRequest("单片下限要在 10 到上限的一半之间（当前上限 " + max + "）");
        }
        if (overlap < 0 || overlap > max / 2) {
            throw BizException.badRequest("重叠字数要在 0 到上限的一半之间（当前上限 " + max + "）");
        }
        if (!"none".equals(store) && !"qdrant".equals(store) && !"mysql".equals(store)) {
            throw BizException.badRequest("向量库只支持 none / qdrant / mysql，填的是 " + store);
        }

        cur.setEmbeddingModel(model);
        cur.setEmbeddingDim(dim);
        cur.setChunkMaxChars(max);
        cur.setChunkMinChars(min);
        cur.setChunkOverlap(overlap);
        cur.setVectorStore(store);
        cur.setVectorUrl(req.getVectorUrl());
        mapper.updateById(cur);
        return cur;
    }

    private String trimTo(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v.trim();
    }
}
