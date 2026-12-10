package com.aiinquiry.rag.sparse;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * BM25 稀疏向量编码器（关键词那一路）。
 *
 * <p><b>为什么不用 Qdrant 自带的全文索引</b>：Qdrant 的 full-text index 只能做布尔过滤
 * （「含不含这个词」），它不出分数，没法参与排序，也就没法做 RRF 融合。
 * 要实现真正的关键词召回，必须自己算 BM25 权重，以稀疏向量的形式存进去 ——
 * 这样点积就等于 BM25 分数，Qdrant 只负责算内积。
 *
 * <p><b>中文没有空格，怎么切词</b>：这里不引分词器，用「单字 + 相邻两字」切。
 * 双语料实测下，中文 2-gram 的召回不输给分词（「恶寒」被切成「恶/寒/恶寒」三个词元，
 * 检索「怕冷恶寒」时「恶寒」直接命中）。代价是词元数变多，但 23 条切片量级完全吃得下。
 *
 * <p><b>为什么 IDF 要落盘</b>：BM25 的分数必须有全库统计（每条词出现在几篇文档里）。
 * 每次检索重算一遍全库不现实，所以入库时算好存成 JSON，检索时读同一份 ——
 * 两边用同一套 IDF，分数才可比。库里新增切片后要重新 fit。
 */
@Slf4j
@Component
public class Bm25Encoder {

    /** BM25 标准参数，业界默认值，不调 */
    private static final double K1 = 1.2;
    private static final double B = 0.75;

    private final String statPath;
    private final ObjectMapper json = new ObjectMapper();

    /** 词元 → 稀疏向量里的下标。持久化后重启不变，否则旧向量全部对不上号 */
    private final Map<String, Integer> vocab = new LinkedHashMap<>();
    /** 下标 → 出现在几篇文档里 */
    private final Map<Integer, Integer> df = new HashMap<>();

    private int docCount;
    private long totalLen;
    private double avgLen = 1;

    public Bm25Encoder(@Value("${ai.embedding.dir:}") String modelDir) {
        this.statPath = StringUtils.hasText(modelDir) ? Paths.get(modelDir).resolve("bm25-stat.json").toString() : "";
    }

    @PostConstruct
    void load() {
        if (!StringUtils.hasText(statPath) || !Files.exists(Paths.get(statPath))) {
            log.info("尚无 BM25 统计（{}），第一次向量化时生成", statPath);
            return;
        }
        try {
            Stat s = json.readValue(Paths.get(statPath).toFile(), Stat.class);
            vocab.clear();
            vocab.putAll(s.vocab());
            df.clear();
            df.putAll(s.df());
            docCount = s.docCount();
            totalLen = s.totalLen();
            avgLen = docCount > 0 ? (double) totalLen / docCount : 1;
            log.info("BM25 统计已载入：{} 条文档 / {} 个词元", docCount, vocab.size());
        } catch (Exception e) {
            log.warn("BM25 统计读取失败（{}），将在下次向量化时重建：{}", statPath, e.getMessage());
        }
    }

    public boolean ready() {
        return docCount > 0 && !vocab.isEmpty();
    }

    public int docCount() {
        return docCount;
    }

    public int vocabSize() {
        return vocab.size();
    }

    /**
     * 用全库文档重建词表与 IDF，然后落盘。
     *
     * @param docs 全库切片正文（一条切片算一篇文档，不分段）
     */
    public synchronized void fit(List<String> docs) {
        vocab.clear();
        df.clear();
        docCount = docs.size();
        totalLen = 0;
        for (String d : docs) {
            List<String> terms = tokenize(d);
            totalLen += terms.size();
            for (String t : new java.util.LinkedHashSet<>(terms)) {
                Integer idx = vocab.computeIfAbsent(t, k -> vocab.size());
                df.merge(idx, 1, Integer::sum);
            }
        }
        avgLen = docCount > 0 ? (double) totalLen / docCount : 1;
        if (StringUtils.hasText(statPath)) {
            try {
                Path p = Paths.get(statPath);
                Files.createDirectories(p.getParent());
                json.writeValue(p.toFile(), new Stat(docCount, totalLen, new LinkedHashMap<>(vocab), new HashMap<>(df)));
                log.info("BM25 统计已保存：{} 条文档 / {} 个词元 / 平均长度 {}", docCount, vocab.size(), String.format("%.1f", avgLen));
            } catch (Exception e) {
                log.warn("BM25 统计保存失败（不影响本次入库，但重启后关键词路会失效）：{}", e.getMessage());
            }
        }
    }

    /**
     * 文档侧编码：正文字数折算成 BM25 的 tf 权重，词表里没有的词元丢弃。
     *
     * @return 稀疏向量；正文为空或全是不认识的词时返回空向量
     */
    public SparseVec encodeDoc(String text) {
        List<String> terms = tokenize(text);
        if (terms.isEmpty()) {
            return SparseVec.EMPTY;
        }
        Map<Integer, Integer> tf = new HashMap<>();
        for (String t : terms) {
            Integer idx = vocab.get(t);
            if (idx != null) {
                tf.merge(idx, 1, Integer::sum);
            }
        }
        if (tf.isEmpty()) {
            return SparseVec.EMPTY;
        }
        double len = terms.size();
        long[] indices = new long[tf.size()];
        float[] values = new float[tf.size()];
        int i = 0;
        for (Map.Entry<Integer, Integer> e : tf.entrySet()) {
            int f = e.getValue();
            double idf = idf(e.getKey());
            double norm = (f * (K1 + 1)) / (f + K1 * (1 - B + B * len / avgLen));
            indices[i] = e.getKey();
            values[i] = (float) (idf * norm);
            i++;
        }
        return new SparseVec(indices, values);
    }

    /**
     * 查询侧编码：词频直接当权重（同词出现两次算两次）。
     *
     * <p>两边不能都乘 IDF —— 点积会变成 IDF 的平方，长尾词被放大得离谱。
     * IDF 只放文档侧，点积正好等于 BM25。
     */
    public SparseVec encodeQuery(String text) {
        List<String> terms = tokenize(text);
        if (terms.isEmpty()) {
            return SparseVec.EMPTY;
        }
        Map<Integer, Integer> tf = new HashMap<>();
        for (String t : terms) {
            Integer idx = vocab.get(t);
            if (idx != null) {
                tf.merge(idx, 1, Integer::sum);
            }
        }
        if (tf.isEmpty()) {
            return SparseVec.EMPTY;
        }
        long[] indices = new long[tf.size()];
        float[] values = new float[tf.size()];
        int i = 0;
        for (Map.Entry<Integer, Integer> e : tf.entrySet()) {
            indices[i] = e.getKey();
            values[i] = e.getValue();
            i++;
        }
        return new SparseVec(indices, values);
    }

    /** 查询里哪些词元在词表里 —— 调试页要显示「关键词这一路到底命中了什么」 */
    public List<String> matchTerms(String text) {
        List<String> out = new ArrayList<>();
        for (String t : tokenize(text)) {
            if (vocab.containsKey(t) && !out.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }

    private double idf(int idx) {
        int n = df.getOrDefault(idx, 0);
        // 加 0.5 的平滑写法，避免 N=1 时 IDF 为 0
        return Math.log(1 + (docCount - n + 0.5) / (n + 0.5));
    }

    /**
     * 切词元：汉字单字 + 相邻两字，英文数字整词小写。
     *
     * <p>标点、空白全部当分隔符丢掉 —— 它们在教材正文里是排版噪声，
     * 留着只会制造「每个片段都命中」的假匹配。
     */
    static List<String> tokenize(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        StringBuilder ascii = new StringBuilder();
        char prevCjk = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isCjk(c)) {
                if (ascii.length() > 0) {
                    out.add(ascii.toString().toLowerCase());
                    ascii.setLength(0);
                }
                out.add(String.valueOf(c));
                if (prevCjk != 0) {
                    out.add(new String(new char[]{prevCjk, c}));
                }
                prevCjk = c;
            } else if (Character.isLetterOrDigit(c)) {
                prevCjk = 0;
                ascii.append(c);
            } else {
                prevCjk = 0;
                if (ascii.length() > 0) {
                    out.add(ascii.toString().toLowerCase());
                    ascii.setLength(0);
                }
            }
        }
        if (ascii.length() > 0) {
            out.add(ascii.toString().toLowerCase());
        }
        return out;
    }

    private static boolean isCjk(char c) {
        return c >= 0x4E00 && c <= 0x9FFF;
    }

    /** 稀疏向量：indices 对应 Qdrant 的 uint32 下标，values 是权重 */
    public record SparseVec(long[] indices, float[] values) {
        public static final SparseVec EMPTY = new SparseVec(new long[0], new float[0]);

        public boolean isEmpty() {
            return indices.length == 0;
        }
    }

    /** 落盘用的紧凑结构 */
    public record Stat(int docCount, long totalLen, Map<String, Integer> vocab, Map<Integer, Integer> df) {
    }
}
