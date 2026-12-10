package com.aiinquiry.rag.embed;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 向量模型的分词器。只干两件事：数 token、编码成 id 序列。
 *
 * <p><b>为什么 token 数要外显</b>：界面上看到的「字数」是汉字个数，模型吃的是 token。
 * 中文大致 1 字 1 token，但表格竖线、标点、英文都要另算 ——
 * 一片 745 字带表格的正文，实际可能 800 多 token，只看字数会误判成「没超」。
 *
 * <p><b>为什么允许降级</b>：模型文件不在时（本地开发没拉模型），知识库模块不该因此起不来。
 * 降级成估算，并让调用方知道「这是估的」，界面上带 ≈ 号，免得把估算值当精确值。
 */
@Slf4j
@Component
public class EmbeddingTokenizer {

    /** 模型的位置编码上限是 512，[CLS]/[SEP] 占两个，正文留给 510 */
    public static final int MAX_TOKENS = 510;

    private final String modelDir;
    private HuggingFaceTokenizer tokenizer;

    public EmbeddingTokenizer(@Value("${ai.embedding.dir:}") String modelDir) {
        this.modelDir = modelDir;
    }

    @PostConstruct
    void init() {
        if (!StringUtils.hasText(modelDir)) {
            log.warn("未配置 ai.embedding.dir，token 数改用估算（精确值需要 tokenizer.json）");
            return;
        }
        Path dir = Paths.get(modelDir);
        Path file = dir.resolve("tokenizer.json");
        if (!Files.exists(file)) {
            log.warn("{} 下没有 tokenizer.json，token 数改用估算", dir.toAbsolutePath());
            return;
        }
        try {
            tokenizer = HuggingFaceTokenizer.builder()
                    .optTokenizerPath(dir)
                    // 不在这里截断：要拿到真实长度才知道有没有超限，截断由 encode(text, max) 负责
                    .optTruncation(false)
                    .build();
            log.info("分词器就绪：{}", file.toAbsolutePath());
        } catch (Exception e) {
            log.warn("分词器加载失败（{}），token 数改用估算：{}", file.toAbsolutePath(), e.getMessage());
        }
    }

    /** 分词器是否真的可用 —— 界面上要用它决定显示精确值还是 ≈ 估算值 */
    public boolean available() {
        return tokenizer != null;
    }

    /**
     * 数 token。分词器不可用时退化成估算，宁可高估也别低估 ——
     * 低估会漏判「超长」，一段本该续切的正文被截掉尾巴还不知道。
     */
    public TokenCount count(String text) {
        if (text == null || text.isBlank()) {
            return new TokenCount(0, !available());
        }
        if (tokenizer == null) {
            return new TokenCount(estimate(text), true);
        }
        try {
            return new TokenCount(rawIds(text).length, false);
        } catch (Exception e) {
            log.warn("分词失败，改用估算：{}", e.getMessage());
            return new TokenCount(estimate(text), true);
        }
    }

    /**
     * 编码并截断到 max 个 token，末尾保留 [SEP]。
     *
     * <p>截断规则：留出末位给 [SEP]，中间直接砍 —— BERT 类模型看的是整体语义，
     * 尾部被砍掉的那几句本来也已经在 512 之外，模型根本看不到。
     */
    public long[] encode(String text, int max) {
        if (tokenizer == null) {
            throw new IllegalStateException("分词器不可用，无法编码");
        }
        long[] ids = rawIds(text);
        if (ids.length <= max) {
            return ids;
        }
        long[] cut = new long[max];
        System.arraycopy(ids, 0, cut, 0, max - 1);
        cut[max - 1] = ids[ids.length - 1];
        return cut;
    }

    private synchronized long[] rawIds(String text) {
        Encoding e = tokenizer.encode(text);
        return e.getIds();
    }

    /**
     * 估算：汉字与中文/全角标点各算 1，空白不算，其余 ASCII 按 3 字符 1 个 token。
     * 再加 2 个特殊 token。
     */
    private static int estimate(String text) {
        int single = 0;
        int ascii = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            if (c >= 0x4E00 && c <= 0x9FFF) {
                single++;                       // 汉字
            } else if (c >= 0x3000 && c <= 0x303F) {
                single++;                       // 中文标点
            } else if (c >= 0xFF00 && c <= 0xFFEF) {
                single++;                       // 全角字符
            } else {
                ascii++;
            }
        }
        return single + (ascii + 2) / 3 + 2;
    }

    /** tokens = token 数；estimated = true 表示这是估算的（分词器没就绪） */
    public record TokenCount(int tokens, boolean estimated) {
    }
}
