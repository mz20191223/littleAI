package com.aiinquiry.rag.embed;

/**
 * 文本 → 向量的提供方。现在只有本地 ONNX 一个实现。
 *
 * <p>抽象成接口不是为了将来接云端，是为了让「向量怎么来的」可替换、可对比：
 * 换模型时只改实现，入库/检索/评测三条链路都不动。真要接百炼或硅基流动，
 * 补一个实现类即可，字段 {@code kb_setting.embedding_provider} 就是开关。
 */
public interface EmbeddingProvider {

    /** 模型标识，写进 payload 方便日后判断「这条向量是哪个模型算的」 */
    String name();

    /** 向量维度。和 Qdrant collection 的 size 必须一致，不一致写不进去 */
    int dim();

    /** 模型文件是否就绪。不就绪时调用方给出明确提示，不要静默产出零向量 */
    boolean available();

    /**
     * 算一条文本的向量（已 L2 归一化）。
     *
     * @param text 正文
     * @return 长度等于 {@link #dim()} 的归一化向量
     */
    float[] embed(String text);
}
