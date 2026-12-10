package com.aiinquiry.rag.store;

import com.aiinquiry.rag.sparse.Bm25Encoder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Qdrant 的 HTTP 客户端。只用 JDK 自带的 HttpClient，不引 qdrant 官方 SDK ——
 * SDK 会把 gRPC、protobuf 一整串依赖拖进来，而我们只用到 4 个接口。
 *
 * <p>用到的接口：建/删 collection、写点、查询（prefetch + RRF）、按条件删点。
 * 这几个都是 REST 上的一行 JSON，自己拼比引 SDK 更好排查 —— 出问题时能把请求体
 * 原样贴出来看。
 */
@Slf4j
@Component
public class QdrantClient {

    private final String baseUrl;
    private final String collection;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    public QdrantClient(@Value("${ai.qdrant.url:http://127.0.0.1:6333}") String baseUrl,
                        @Value("${ai.qdrant.collection:kb_chunks_v1}") String collection) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.collection = collection;
    }

    public String collectionName() {
        return collection;
    }

    public String baseUrl() {
        return baseUrl;
    }

    /** 服务在不在。返回 false 而不是抛异常：检索接口要能降级成「只用关键词」 */
    public boolean ping() {
        try {
            JsonNode r = send("GET", "/collections", null);
            return r != null;
        } catch (Exception e) {
            log.warn("Qdrant 连不上（{}）：{}", baseUrl, e.getMessage());
            return false;
        }
    }

    /** 集合现状；不存在返回 null */
    public CollectionInfo info() {
        try {
            JsonNode r = send("GET", "/collections/" + collection, null);
            if (r == null) {
                return null;
            }
            JsonNode result = r.path("result");
            JsonNode params = result.path("config").path("params");
            JsonNode dense = params.path("vectors").path("dense");
            int dim = dense.path("size").asInt(0);
            long points = result.path("points_count").asLong(0);
            return new CollectionInfo(dim, points);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 重建集合。维度不一致时必须重建 —— Qdrant 不支持改维度，
     * 而维度对不上时写入会直接报错，越早报越好。
     */
    public void recreate(int dim) {
        try {
            send("DELETE", "/collections/" + collection, null);
        } catch (Exception ignored) {
            // 不存在就算了
        }
        ObjectNode body = json.createObjectNode();
        ObjectNode vectors = body.putObject("vectors");
        ObjectNode dense = vectors.putObject("dense");
        dense.put("size", dim);
        dense.put("distance", "Cosine");
        body.putObject("sparse_vectors").putObject("bm25");
        send("PUT", "/collections/" + collection, body.toString());
        index("chunkId", "integer");
        index("baseId", "integer");
        index("categoryId", "integer");
        index("auditStatus", "integer");
        index("section", "keyword");
        log.info("Qdrant 集合 {} 已重建：{} 维稠密 + bm25 稀疏", collection, dim);
    }

    private void index(String field, String type) {
        try {
            ObjectNode body = json.createObjectNode();
            body.put("field_name", field);
            body.put("field_schema", type);
            send("PUT", "/collections/" + collection + "/index?wait=true", body.toString());
        } catch (Exception e) {
            log.warn("payload 索引 {} 建失败（不影响检索，只是过滤会慢）：{}", field, e.getMessage());
        }
    }

    /** 批量写点。id 由调用方保证不重复 */
    public void upsert(List<Point> points) {
        if (points.isEmpty()) {
            return;
        }
        ObjectNode body = json.createObjectNode();
        ArrayNode arr = body.putArray("points");
        for (Point p : points) {
            ObjectNode node = arr.addObject();
            node.put("id", p.id());
            ObjectNode vec = node.putObject("vector");
            ArrayNode dense = vec.putArray("dense");
            for (float f : p.dense()) {
                dense.add(f);
            }
            if (p.sparse() != null && !p.sparse().isEmpty()) {
                ObjectNode sp = vec.putObject("bm25");
                ArrayNode idx = sp.putArray("indices");
                for (long i : p.sparse().indices()) {
                    idx.add(i);
                }
                ArrayNode val = sp.putArray("values");
                for (float f : p.sparse().values()) {
                    val.add(f);
                }
            }
            ObjectNode payload = node.putObject("payload");
            p.payload().forEach((k, v) -> payload.set(k, json.valueToTree(v)));
        }
        send("PUT", "/collections/" + collection + "/points?wait=true", body.toString());
    }

    /**
     * 双路召回 + RRF 融合。
     *
     * <p><b>为什么在 Qdrant 里做融合而不是拉两批回来自己算</b>：RRF 只需要名次，
     * 不需要分数可比 —— 稠密余弦在 0~1，BM25 无上界，两者分数根本不能相加；
     * 按名次融合正好绕开这个不可比问题。Qdrant 的 prefetch + fusion 一趟就出结果，
     * 少一次网络往返，也少一份要维护的融合代码。
     *
     * @param dense  稠密查询向量
     * @param sparse 关键词查询向量，空则只走稠密
     * @param limit  每路各取多少条候选（不是最终条数）
     * @param topK   融合后返回多少条
     * @param filter Qdrant 过滤条件，null 表示不过滤
     */
    public List<Hit> search(float[] dense, Bm25Encoder.SparseVec sparse, int limit, int topK, Map<String, Object> filter) {
        ObjectNode body = json.createObjectNode();
        ArrayNode prefetch = body.putArray("prefetch");

        ObjectNode d = prefetch.addObject();
        ArrayNode dv = d.putArray("query");
        for (float f : dense) {
            dv.add(f);
        }
        d.put("using", "dense");
        d.put("limit", limit);

        if (sparse != null && !sparse.isEmpty()) {
            ObjectNode s = prefetch.addObject();
            ObjectNode sv = s.putObject("query");
            ArrayNode idx = sv.putArray("indices");
            for (long i : sparse.indices()) {
                idx.add(i);
            }
            ArrayNode val = sv.putArray("values");
            for (float f : sparse.values()) {
                val.add(f);
            }
            s.put("using", "bm25");
            s.put("limit", limit);
        }

        ObjectNode fusion = body.putObject("query");
        fusion.put("fusion", "rrf");
        body.put("limit", topK);
        body.put("with_payload", true);
        if (filter != null && !filter.isEmpty()) {
            body.set("filter", json.valueToTree(filter));
        }

        JsonNode r = send("POST", "/collections/" + collection + "/points/query", body.toString());
        List<Hit> hits = new ArrayList<>();
        if (r == null) {
            return hits;
        }
        for (JsonNode p : r.path("result").path("points")) {
            Map<String, Object> payload = new LinkedHashMap<>();
            JsonNode pj = p.path("payload");
            pj.fieldNames().forEachRemaining(k -> payload.put(k, toJava(pj.get(k))));
            hits.add(new Hit(p.path("id").asLong(), p.path("score").asDouble(), payload));
        }
        return hits;
    }

    /**
     * 只走一路的检索，给调试页用。
     *
     * <p>融合后的名次看不出「这一条是被哪一路捞上来的」，而排查召回问题时
     * 「稠密捞到了、关键词没捞到」和「两路都捞到了但融合后排错」是两种完全不同的
     * 毛病，要分开看。
     */
    public List<Hit> searchSingle(String using, float[] dense, Bm25Encoder.SparseVec sparse,
                                  int limit, Map<String, Object> filter) {
        ObjectNode body = json.createObjectNode();
        if ("bm25".equals(using)) {
            if (sparse == null || sparse.isEmpty()) {
                return List.of();
            }
            ObjectNode q = body.putObject("query");
            ArrayNode idx = q.putArray("indices");
            for (long i : sparse.indices()) {
                idx.add(i);
            }
            ArrayNode val = q.putArray("values");
            for (float f : sparse.values()) {
                val.add(f);
            }
        } else {
            ArrayNode dv = body.putArray("query");
            for (float f : dense) {
                dv.add(f);
            }
        }
        body.put("using", using);
        body.put("limit", limit);
        body.put("with_payload", true);
        if (filter != null && !filter.isEmpty()) {
            body.set("filter", json.valueToTree(filter));
        }
        JsonNode r = send("POST", "/collections/" + collection + "/points/query", body.toString());
        List<Hit> hits = new ArrayList<>();
        if (r == null) {
            return hits;
        }
        for (JsonNode p : r.path("result").path("points")) {
            Map<String, Object> payload = new LinkedHashMap<>();
            JsonNode pj = p.path("payload");
            pj.fieldNames().forEachRemaining(k -> payload.put(k, toJava(pj.get(k))));
            hits.add(new Hit(p.path("id").asLong(), p.path("score").asDouble(), payload));
        }
        return hits;
    }

    /** 按 payload 条件删点，用于重切/删切片时清掉旧向量，避免留孤儿 */
    public void deleteByChunkId(long chunkId) {
        ObjectNode body = json.createObjectNode();
        ObjectNode filter = body.putObject("filter");
        ArrayNode must = filter.putArray("must");
        ObjectNode cond = must.addObject();
        cond.put("key", "chunkId");
        cond.putObject("match").put("value", chunkId);
        try {
            send("POST", "/collections/" + collection + "/points/delete?wait=true", body.toString());
        } catch (Exception e) {
            log.warn("删除切片 {} 的向量失败（{}），可能在库里留了孤儿点", chunkId, e.getMessage());
        }
    }

    public void clearAll() {
        try {
            ObjectNode body = json.createObjectNode();
            body.putObject("filter").putArray("must");
            send("POST", "/collections/" + collection + "/points/delete?wait=true", body.toString());
        } catch (Exception e) {
            log.warn("清空集合失败：{}", e.getMessage());
        }
    }

    /** 库里有几个点 */
    public long count() {
        CollectionInfo i = info();
        return i == null ? 0 : i.points();
    }

    private static Object toJava(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        if (n.isTextual()) {
            return n.asText();
        }
        if (n.isNumber()) {
            return n.numberValue();
        }
        if (n.isBoolean()) {
            return n.asBoolean();
        }
        return n.toString();
    }

    private JsonNode send(String method, String path, String body) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json");
            if (body == null) {
                b.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                b.method(method, HttpRequest.BodyPublishers.ofString(body));
            }
            HttpResponse<String> resp = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 300) {
                throw new IllegalStateException("Qdrant " + method + " " + path + " 返回 " + resp.statusCode() + "：" + trim(resp.body()));
            }
            return resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Qdrant 请求失败（" + method + " " + path + "）：" + e.getMessage(), e);
        }
    }

    private static String trim(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }

    public record CollectionInfo(int dim, long points) {
    }

    public record Point(long id, float[] dense, Bm25Encoder.SparseVec sparse, Map<String, Object> payload) {
    }

    public record Hit(long id, double score, Map<String, Object> payload) {
    }
}
