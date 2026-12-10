package com.aiinquiry.rag.embed;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 本地 ONNX 推理。模型 bge-base-zh-v1.5 量化版（int8，99MB，768 维）。
 *
 * <p><b>池化用 [CLS]</b>：bge 系列是「用第一个 token 的表征当整句向量」训练的，
 * 对它取 mean pooling 会掉分。这和 OpenAI 那类模型不同，换模型必须重看训练方式。
 *
 * <p><b>必须 L2 归一化</b>：collection 的 distance 用 Cosine，而 Qdrant 只在检索时
 * 归一化查询向量，入库向量是谁写进去就是谁 —— 不归一化会让内积和余弦混在一起算。
 *
 * <p><b>线程数与内存</b>：服务器 3.4G 内存、JVM 已经吃了 640M。
 * intra-op 限 2 线程，既避免抢满核影响接口响应，也把推理张量的临时内存压住。
 */
@Slf4j
@Component
public class OnnxEmbeddingProvider implements EmbeddingProvider {

    /** bge 位置编码上限 512，[CLS]/[SEP] 占两个 */
    private static final int MAX_TOKENS = EmbeddingTokenizer.MAX_TOKENS;
    private static final String DEFAULT_MODEL = "bge-base-zh-v1.5";

    private final EmbeddingTokenizer tokenizer;
    private final String modelDir;
    private final String fileName;

    private OrtEnvironment env;
    private OrtSession session;
    /** 按名字记住每个输入是「ids / mask / 别的」，避免每次推理都重判 */
    private List<String> inputNames;
    private int dim;
    private boolean hasTokenTypeIds;

    public OnnxEmbeddingProvider(EmbeddingTokenizer tokenizer,
                                 @Value("${ai.embedding.dir:}") String modelDir,
                                 @Value("${ai.embedding.file:model_quantized.onnx}") String fileName) {
        this.tokenizer = tokenizer;
        this.modelDir = modelDir;
        this.fileName = fileName;
    }

    @PostConstruct
    void init() {
        if (!StringUtils.hasText(modelDir)) {
            log.warn("未配置 ai.embedding.dir，向量化不可用（切片、审核、检索文字部分不受影响）");
            return;
        }
        Path model = Paths.get(modelDir).resolve(fileName);
        if (!Files.exists(model)) {
            log.warn("模型文件不存在：{}，向量化不可用", model.toAbsolutePath());
            return;
        }
        try {
            env = OrtEnvironment.getEnvironment();
            OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
            opts.setIntraOpNumThreads(2);
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            session = env.createSession(model.toString(), opts);
            inputNames = List.copyOf(session.getInputNames());
            hasTokenTypeIds = inputNames.stream().anyMatch(n -> n.contains("token_type"));
            dim = readDim(session);
            log.info("向量模型就绪：{}（{} 维，输入 {}）", model.getFileName(), dim, inputNames);
        } catch (Exception e) {
            log.error("向量模型加载失败（{}），向量化不可用：{}", model.toAbsolutePath(), e.getMessage());
            session = null;
        }
    }

    @PreDestroy
    void close() {
        try {
            if (session != null) {
                session.close();
            }
        } catch (Exception ignored) {
            // 关机阶段，关不掉也无所谓
        }
    }

    @Override
    public String name() {
        return DEFAULT_MODEL;
    }

    @Override
    public int dim() {
        return dim > 0 ? dim : 768;
    }

    @Override
    public boolean available() {
        return session != null && tokenizer.available();
    }

    @Override
    public float[] embed(String text) {
        if (!available()) {
            throw new IllegalStateException("向量模型未就绪，检查 ai.embedding.dir 与模型文件");
        }
        long[] ids = tokenizer.encode(text, MAX_TOKENS + 2);
        long[] mask = new long[ids.length];
        java.util.Arrays.fill(mask, 1L);
        long[] types = new long[ids.length];

        Map<String, OnnxTensor> feeds = new HashMap<>();
        try {
            for (String in : inputNames) {
                if (in.contains("input_ids")) {
                    feeds.put(in, OnnxTensor.createTensor(env, new long[][]{ids}));
                } else if (in.contains("attention_mask")) {
                    feeds.put(in, OnnxTensor.createTensor(env, new long[][]{mask}));
                } else if (in.contains("token_type_ids") && hasTokenTypeIds) {
                    feeds.put(in, OnnxTensor.createTensor(env, new long[][]{types}));
                }
            }
            if (feeds.isEmpty()) {
                throw new IllegalStateException("模型没有 input_ids 输入，检查模型导出格式：" + inputNames);
            }
            try (OrtSession.Result out = session.run(feeds)) {
                return pool(out);
            }
        } catch (Exception e) {
            throw new IllegalStateException("向量推理失败：" + e.getMessage(), e);
        } finally {
            feeds.values().forEach(OnnxTensor::close);
        }
    }

    /**
     * 取 [CLS] 那一行（序列第 0 位）当整句向量，再做 L2 归一化。
     *
     * <p>输出形状 [1, seq, dim]，个别模型导出成 [1, dim]（已经池化过），两种都接。
     */
    private float[] pool(OrtSession.Result out) throws Exception {
        float[][][] hidden = null;
        for (Map.Entry<String, ai.onnxruntime.OnnxValue> e : out) {
            Object v = e.getValue().getValue();
            if (v instanceof float[][][] h) {
                hidden = h;
                break;
            }
            if (v instanceof float[][] pooled && hidden == null) {
                return l2(pooled[0]);
            }
        }
        if (hidden == null) {
            throw new IllegalStateException("模型输出里没有 float 张量，检查导出格式");
        }
        return l2(hidden[0][0]);
    }

    private static float[] l2(float[] v) {
        double sum = 0;
        for (float x : v) {
            sum += (double) x * x;
        }
        double norm = Math.sqrt(sum);
        if (norm < 1e-9) {
            return v;
        }
        float[] r = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            r[i] = (float) (v[i] / norm);
        }
        return r;
    }

    /** 从输出张量形状里读出维度，避免「代码写 768、模型是 1024」这种只在写入时才报的错 */
    private static int readDim(OrtSession s) {
        for (String name : s.getOutputNames()) {
            try {
                TensorInfo info = (TensorInfo) s.getOutputInfo().get(name).getInfo();
                long[] shape = info.getShape();
                if (shape.length == 3 && shape[2] > 0) {
                    return (int) shape[2];
                }
                if (shape.length == 2 && shape[1] > 0) {
                    return (int) shape[1];
                }
            } catch (Exception ignored) {
                // 换下一个输出
            }
        }
        return 0;
    }
}
