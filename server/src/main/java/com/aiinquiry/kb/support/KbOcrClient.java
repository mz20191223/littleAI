package com.aiinquiry.kb.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把教材里的表格截图识别成文字表格。
 *
 * <p>教材中「证型／病机／症状／治法／代表方剂」这类核心内容常排成图片，
 * 图里的字不在 PDF 文本层里，只能靠识别。
 *
 * <p><b>三条实测踩出来的规矩</b>（换任何一本教材都成立）：
 * <ol>
 *   <li>必须传 JPEG。同一张 PNG 会被静默返回空结果，不报错，最容易误判成「这张图没内容」。</li>
 *   <li>偶发空结果要重试。重试一次必好，且两次结果逐字一致，说明不是随机波动。</li>
 *   <li>示意图会让输出失控（把几个词重复上千遍）。所以要检测「同一段话反复出现」并判失败，
 *       不能让一万字废话进了知识库。</li>
 * </ol>
 *
 * <p>返回的是 markdown 表格。识别不出表格就返回普通段落 —— 有些图是流程图，那也留着比丢掉好。
 */
@Slf4j
@Component
public class KbOcrClient {

    private final String apiKey;
    private final String baseUrl;
    private final ObjectMapper json = new ObjectMapper();

    public KbOcrClient(@Value("${llm.api-key:}") String apiKey,
                       @Value("${llm.base-url:https://api.deepseek.com}") String baseUrl) {
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
    }

    public boolean configured() {
        return StringUtils.hasText(apiKey);
    }

    /**
     * 识别一张图。
     *
     * @param jpeg 已经是 JPEG 编码的字节（调用方负责转）
     * @return markdown 文本；识别不出或失败返回 null
     */
    public String recognize(byte[] jpeg) {
        if (!configured() || jpeg == null || jpeg.length == 0) {
            return null;
        }
        // 空结果重试一次：实测这是接口侧偶发，不是图片问题
        for (int attempt = 0; attempt < 2; attempt++) {
            String raw = post(jpeg);
            if (raw == null) {
                continue;
            }
            String md = toMarkdown(clean(raw));
            if (md.isEmpty()) {
                log.warn("表格识别返回空内容（原始 {} 字节，第 {} 次）", raw.length(), attempt + 1);
                continue;
            }
            if (runaway(md)) {
                log.info("表格识别输出失控，按失败处理（{} 字节）", md.length());
                return null;
            }
            return md;
        }
        return null;
    }

    // ------------------------------------------------------------ 请求

    private String post(byte[] jpeg) {
        MultipartBodyBuilder mb = new MultipartBodyBuilder();
        mb.part("purpose", "rich_layout_recognition");
        mb.part("file", new ByteArrayResource(jpeg) {
            @Override
            public String getFilename() {
                return "figure.jpg";
            }
        }, MediaType.IMAGE_JPEG).filename("figure.jpg");
        MultiValueMap<String, org.springframework.http.HttpEntity<?>> body = mb.build();

        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build());
        factory.setReadTimeout(Duration.ofSeconds(150));
        RestClient client = RestClient.builder().requestFactory(factory).baseUrl(baseUrl).build();

        String raw;
        try {
            raw = client.post()
                    .uri("/v1/tools/ocr")
                    .header("Authorization", "Bearer " + apiKey)
                    .body(body)
                    .retrieve()
                    .body(String.class);
        } catch (Exception e) {
            log.warn("表格识别请求失败：{} {}", e.getClass().getSimpleName(), e.getMessage());
            return null;
        }
        log.info("表格识别原始返回 {} 字节：{}", raw == null ? 0 : raw.length(),
                raw == null ? "null" : raw.substring(0, Math.min(200, raw.length())));
        try {
            JsonNode root = json.readTree(raw);
            if (root.hasNonNull("error")) {
                log.warn("表格识别接口报错：{}", root.path("error").path("message").asText(""));
                return null;
            }
            JsonNode pages = root.path("pages");
            if (!pages.isArray() || pages.isEmpty()) {
                log.warn("表格识别返回里没有 pages 字段");
                return null;
            }
            StringBuilder sb = new StringBuilder();
            for (JsonNode p : pages) {
                String t = p.path("text").asText("");
                if (!t.isBlank()) {
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(t);
                }
            }
            return sb.toString();
        } catch (Exception e) {
            log.warn("表格识别返回解析不了：{}", e.getMessage());
            return null;
        }
    }

    // ------------------------------------------------------------ 清洗

    /** 去掉模型夹带的定位标记，只留文字 */
    static String clean(String t) {
        if (t == null) {
            return "";
        }
        // 标记形如 <｜ref｜>表格<｜/ref｜><｜box｜>[[1,2,3,4]]<｜/box｜>，整块删掉才是原始顺序
        String s = t.replaceAll("<｜ref｜>[^<]{0,20}<｜/ref｜>", "");
        s = s.replaceAll("<｜box｜>\\[\\[[\\d,\\s]+\\]\\]<｜/box｜>", "");
        s = s.replaceAll("<[^>]*\\bref\\b[^>]*>[^<]{0,20}</\\w+>", "");
        s = s.replaceAll("<[^>]*\\bbox\\b[^>]*>", "");
        return s;
    }

    /** 把识别结果整理成 markdown：HTML 表格转成 md 表格，其余按段落 */
    static String toMarkdown(String t) {
        if (t == null || t.isBlank()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        int last = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<table[\\s\\S]*?</table>", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(t);
        while (m.find()) {
            out.append(t, last, m.start());
            String tbl = htmlTableToMd(m.group());
            if (!tbl.isEmpty()) {
                out.append("\n\n").append(tbl).append("\n\n");
            }
            last = m.end();
        }
        out.append(t.substring(last));
        return out.toString()
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
    }

    static String htmlTableToMd(String html) {
        List<List<String>> rows = new ArrayList<>();
        java.util.regex.Matcher tr = java.util.regex.Pattern
                .compile("<tr[^>]*>([\\s\\S]*?)</tr>", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(html);
        while (tr.find()) {
            List<String> cells = new ArrayList<>();
            java.util.regex.Matcher td = java.util.regex.Pattern
                    .compile("<(td|th)([^>]*)>([\\s\\S]*?)</\\1>",
                            java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(tr.group(1));
            while (td.find()) {
                String attrs = td.group(2) == null ? "" : td.group(2);
                int span = 1;
                java.util.regex.Matcher cs = java.util.regex.Pattern
                        .compile("colspan\\s*=\\s*\"?(\\d+)", java.util.regex.Pattern.CASE_INSENSITIVE)
                        .matcher(attrs);
                if (cs.find()) {
                    span = Math.max(1, Math.min(20, Integer.parseInt(cs.group(1))));
                }
                String txt = td.group(3).replaceAll("<[^>]+>", "")
                        .replaceAll("\\s+", " ")
                        .replace("|", "／")
                        .strip();
                cells.add(txt);
                // 合并单元格在 md 里没有对应写法，补空格保证列数对齐
                for (int k = 1; k < span; k++) {
                    cells.add("");
                }
            }
            if (!cells.isEmpty()) {
                rows.add(cells);
            }
        }
        if (rows.isEmpty()) {
            return "";
        }
        int cols = 0;
        for (List<String> r : rows) {
            cols = Math.max(cols, r.size());
        }
        StringBuilder sb = new StringBuilder();
        sb.append("| ").append(pad(rows.get(0), cols)).append(" |\n");
        sb.append("|");
        for (int i = 0; i < cols; i++) {
            sb.append(" --- |");
        }
        for (int i = 1; i < rows.size(); i++) {
            sb.append("\n| ").append(pad(rows.get(i), cols)).append(" |");
        }
        return sb.toString();
    }

    private static String pad(List<String> row, int cols) {
        List<String> c = new ArrayList<>(row);
        while (c.size() < cols) {
            c.add("");
        }
        return String.join(" | ", c);
    }

    /** 同一段 60 字反复出现超过 3 次 = 模型跑飞，内容不可用 */
    static boolean runaway(String text) {
        String t = text == null ? "" : text.replaceAll("\\s+", "");
        if (t.length() < 300) {
            return false;
        }
        Map<String, Integer> seg = new LinkedHashMap<>();
        int step = 60;
        for (int i = 0; i + step < t.length(); i += step) {
            seg.merge(t.substring(i, i + step), 1, Integer::sum);
        }
        for (int v : seg.values()) {
            if (v > 3) {
                return true;
            }
        }
        return false;
    }
}
