package com.aiinquiry.agent.llm;

import com.aiinquiry.common.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 只负责把提示词发给模型、把回答拿回来。判定、计分不在这里。
 */
@Component
public class LlmClient {

    private final String apiKey;
    private final String baseUrl;
    private final String defaultModel;
    private final int timeoutSeconds;
    private final ObjectMapper json = new ObjectMapper();

    public LlmClient(@Value("${llm.api-key:}") String apiKey,
                     @Value("${llm.base-url:https://api.deepseek.com}") String baseUrl,
                     @Value("${llm.model:deepseek-chat}") String defaultModel,
                     @Value("${llm.timeout-seconds:60}") int timeoutSeconds) {
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
        this.defaultModel = defaultModel;
        this.timeoutSeconds = timeoutSeconds;
    }

    public boolean configured() {
        return StringUtils.hasText(apiKey);
    }

    public String defaultModel() {
        return defaultModel;
    }

    /**
     * 发一轮对话，返回模型的原样回答。
     *
     * @param model 传空则用配置里的默认模型
     */
    public String chat(String prompt, String model, BigDecimal temperature, Integer maxTokens) {
        return chatWithUsage(prompt, model, temperature, maxTokens).text();
    }

    /** 同一轮对话，连用量一起返回。要算成本的调用点（问诊主链路）走这个 */
    public Reply chatWithUsage(String prompt, String model, BigDecimal temperature, Integer maxTokens) {
        return chatMessagesWithUsage(List.of(Map.of("role", "user", "content", prompt)),
                model, temperature, maxTokens);
    }

    /**
     * 多轮对话。
     *
     * <p>新的问诊流程需要把「已经问过什么、患者怎么答的」一起交给模型，否则它每轮都
     * 从零开始规划，会把问过的再问一遍。system 提示词由调用方放在第一条。
     */
    public String chatMessages(List<Map<String, String>> messages, String model,
                               BigDecimal temperature, Integer maxTokens) {
        return chatMessagesWithUsage(messages, model, temperature, maxTokens).text();
    }

    public Reply chatMessagesWithUsage(List<Map<String, String>> messages, String model,
                                       BigDecimal temperature, Integer maxTokens) {
        if (!configured()) {
            throw BizException.badRequest("还没配模型密钥：启动前设置环境变量 AI_LLM_KEY，或在 application.yml 里填 llm.api-key");
        }
        String useModel = StringUtils.hasText(model) ? model.trim() : defaultModel;

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", useModel);
        body.put("messages", messages);
        body.put("temperature", temperature == null ? 0.0 : temperature.doubleValue());
        if (maxTokens != null && maxTokens > 0) {
            body.put("max_tokens", maxTokens);
        }

        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build());
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        RestClient client = RestClient.builder().requestFactory(factory).baseUrl(baseUrl).build();

        String raw;
        try {
            raw = client.post()
                    .uri("/chat/completions")
                    .header("Authorization", "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
        } catch (Exception e) {
            throw new BizException(50002, 502, "调模型失败：" + e.getMessage());
        }
        try {
            JsonNode root = json.readTree(raw);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (content.isMissingNode() || content.isNull()) {
                throw new BizException(50002, 502, "模型没有返回内容：" + abbreviate(raw));
            }
            return new Reply(content.asText(), root.path("model").asText(useModel), usageOf(root.path("usage")));
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(50002, 502, "模型返回解析不了：" + abbreviate(raw));
        }
    }

    /**
     * 用量。注意这是**服务商自己报的数**，不是本地按字数估的：
     * 中文一个字通常占 1 个 token 上下，但提示词里混着编号、标点、英文药名，估不准。
     *
     * <p>拿不到 usage 时全填 -1 而不是 0 —— 0 会被当成「这次没花 token」，
     * 汇总时悄悄少算；-1 在界面上显示成「未返回」，一眼看得出是接口没给。
     */
    private Usage usageOf(JsonNode u) {
        if (u == null || u.isMissingNode() || u.isNull()) {
            return new Usage(-1, -1, -1);
        }
        return new Usage(u.path("prompt_tokens").asInt(-1),
                u.path("completion_tokens").asInt(-1),
                u.path("total_tokens").asInt(-1));
    }

    private String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }

    /**
     * 一次调用的用量。
     *
     * <p>{@code promptTokens} 是输入（提示词整段，含召回片段），
     * {@code completionTokens} 是输出。两个分开记才看得出成本在哪一头：
     * 问诊链路提示词里塞着整段教材，输入通常是输出的一两百倍，
     * 想省成本要压的是候选片段数量，不是让模型少说话。
     *
     * @param promptTokens     输入 token；-1 = 服务商没返回
     * @param completionTokens 输出 token；-1 = 服务商没返回
     * @param totalTokens      合计；-1 = 服务商没返回
     */
    public record Usage(int promptTokens, int completionTokens, int totalTokens) {
        public static final Usage UNKNOWN = new Usage(-1, -1, -1);
    }

    /** 一次调用的完整结果：回答原文 + 实际用的模型名 + 用量 */
    public record Reply(String text, String model, Usage usage) {
    }
}
