package com.aiinquiry.kb.support;

import com.aiinquiry.agent.llm.LlmClient;
import com.aiinquiry.kb.entity.KbCategory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 目录归类器：把「标题清单」交给模型，让它判断每个标题是疾病名、栏目还是条文，以及属于哪类知识。
 *
 * <p><b>为什么要把这件事交给模型</b>：疾病边界不能靠「第X节」这种正则认。
 * 「第X节」是某一本书的排版记号，换一家出版社写成「01 头痛」「一、头痛」「头痛（上）」，
 * 正则立刻失效，而且是静默失效 —— 不报错，只是把整本书归进一个库。
 * 模型看的是标题的内容（「头痛」「眩晕」都是病名），跟排版无关。
 *
 * <p><b>它只干这一件事</b>：输出是 {@code kind} 三选一 + {@code cat} 白名单编码，不给自由文本。
 * 白名单外的编码直接丢弃，不重试 —— 和问诊链路里「chunk_id 必须在召回集内」是同一条规矩：
 * 不靠提示词约束，靠白名单约束。
 *
 * <p><b>失败不阻断</b>：模型超时、返回乱码、没配密钥，一律返回空表，
 * 由 {@link KbSplitter} 退回关键词规则。归错类的结果只是「类型不准」，
 * 而卡住上传的结果是「一个人也没法用」。
 */
@Component
@RequiredArgsConstructor
public class KbTocClassifier {

    /** 单次送多少条标题。一本教材几百个标题，分几批问，每批之间互不影响 */
    private static final int BATCH = 120;

    /** 输出上限：120 条 × 每条约 15 token，留足余量 */
    private static final int MAX_TOKENS = 3000;

    private final LlmClient llm;
    private final ObjectMapper json = new ObjectMapper();

    public boolean available() {
        return llm.configured();
    }

    /**
     * @param titles 标题清单，下标即标题序号（与 {@link KbSplitter#scanTitles} 的输出一一对应）
     * @param cats   本次参与的知识类型，用来生成编码白名单
     * @return 序号 → 标注。可能小于 titles 的数量：没标到的走规则兜底
     */
    public Map<Integer, KbSplitter.TocMark> classify(List<String> titles, List<KbCategory> cats, String docTitle) {
        Map<Integer, KbSplitter.TocMark> out = new LinkedHashMap<>();
        if (titles == null || titles.isEmpty() || cats == null || cats.isEmpty()) {
            return out;
        }
        // 一本书里「【病因病机】」会出现上百次，逐条问模型既慢又费。
        // 先去重成「标题文字」，问回来的标注再回填到每个序号上。
        List<String> uniq = new ArrayList<>();
        java.util.Map<String, Integer> keyIdx = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>(titles.size());
        for (String t : titles) {
            String k = key(t);
            keys.add(k);
            if (!keyIdx.containsKey(k)) {
                keyIdx.put(k, uniq.size());
                uniq.add(k);
            }
        }
        Map<Integer, KbSplitter.TocMark> byUniq = new LinkedHashMap<>();
        for (int from = 0; from < uniq.size(); from += BATCH) {
            int to = Math.min(from + BATCH, uniq.size());
            String prompt = buildPrompt(uniq, from, to, cats, docTitle);
            String raw;
            try {
                raw = llm.chat(prompt, null, BigDecimal.ZERO, MAX_TOKENS);
            } catch (RuntimeException e) {
                // 已经拿到的批次保留，剩下的退回规则 —— 半份结果也比零份好
                break;
            }
            byUniq.putAll(parse(raw, from, to, cats));
        }
        for (int i = 0; i < keys.size(); i++) {
            KbSplitter.TocMark m = byUniq.get(keyIdx.get(keys.get(i)));
            if (m != null) {
                out.put(i, m);
            }
        }
        return out;
    }

    /** 去重键：去掉 # 标记与首尾空白，同一文本共用一份标注 */
    private static String key(String t) {
        return t == null ? "" : t.strip().replaceFirst("^#{1,3}\\s*", "");
    }

    // ------------------------------------------------------------ 提示词

    private String buildPrompt(List<String> titles, int from, int to, List<KbCategory> cats, String docTitle) {
        StringBuilder sb = new StringBuilder(2048);

        sb.append("你是中医教材的目录分析助手。").append('\n');
        sb.append("下面是一本教材解析出来的标题清单，每行格式为「序号 | 标题文字」。").append('\n');
        sb.append("教材名：").append(StringUtils.hasText(docTitle) ? docTitle : "未命名").append('\n');
        sb.append("本次给出第 ").append(from).append(" 到 ").append(to - 1)
                .append(" 条，共 ").append(titles.size()).append(" 条。\n\n");

        sb.append("【任务】\n");
        sb.append("判断每个标题在书里扮演的角色，并标注它属于哪类知识。\n\n");

        sb.append("【判断规则】\n");
        sb.append("1. kind 三选一：\n");
        sb.append("   disease = 这是一个疾病名，即患者会来就诊的病（如 头痛、眩晕、中风、不寐、咳嗽）。\n");
        sb.append("   section = 这是疾病内部的一个栏目（如 病因病机、诊断依据、辨证论治、预防调护）。\n");
        sb.append("   leaf    = 这是栏目下面的具体条目或证型（如 风寒外束、风热上扰、肝阳上亢）。\n");
        sb.append("2. cat 只能从下列编码里选，一个都套不上就填空字符串：\n");
        for (KbCategory c : cats) {
            if (c.getCode() == null) {
                continue;
            }
            sb.append("   ").append(c.getCode()).append(" = ").append(c.getName()).append('\n');
        }
        sb.append("3. 常见对应关系（仅当编码在白名单里时使用）：\n");
        sb.append("   诊断依据/诊查要点/检查 → diagnosis\n");
        sb.append("   病证鉴别/类证鉴别/鉴别诊断 → differential\n");
        sb.append("   辨证论治/证治分类/分证论治/证型/证候 → syndrome\n");
        sb.append("   预防调护/护理/调摄/宜忌 → care\n");
        sb.append("   危险信号/变证/急症/重症 → redflag\n");
        sb.append("   科室归属/转诊/就诊指导 → department\n");
        sb.append("   概述/定义/病因病机/转归/预后 → overview\n");
        sb.append("4. 一本书里的疾病名通常同级、连续排列；章标题（如「第三章 脑系病证」「第二章 心脑病证」）不是疾病，");
        sb.append("标 section 且 cat 留空。\n");
        sb.append("5. 标题里已经包含上级疾病名的，不是新疾病，是证型或条文 —— ")
                .append("例如上级是「头痛」时，「风寒头痛」「肝阳头痛」都标 leaf 且 cat=syndrome。\n");
        sb.append("6. 纯编号或纯栏目词（如「一、」「附」「小结」）标 section 且 cat 留空。\n");
        sb.append("7. 拿不准就标 leaf 且 cat 留空，不要猜。编一个编码比空着危害大。\n\n");

        sb.append("【示例】\n");
        sb.append("输入：\n");
        sb.append("0 | 第三章 脑系病证\n");
        sb.append("1 | 第一节 头痛\n");
        sb.append("2 | 病因病机\n");
        sb.append("3 | 诊断依据\n");
        sb.append("4 | 辨证论治\n");
        sb.append("5 | 风寒外束\n");
        sb.append("6 | 风热上扰\n");
        sb.append("7 | 预防调护\n");
        sb.append("8 | 第二节 眩晕\n");
        sb.append("输出：\n");
        sb.append("[{\"i\":0,\"kind\":\"section\",\"cat\":\"\"},")
                .append("{\"i\":1,\"kind\":\"disease\",\"cat\":\"\"},")
                .append("{\"i\":2,\"kind\":\"section\",\"cat\":\"overview\"},")
                .append("{\"i\":3,\"kind\":\"section\",\"cat\":\"diagnosis\"},")
                .append("{\"i\":4,\"kind\":\"section\",\"cat\":\"syndrome\"},")
                .append("{\"i\":5,\"kind\":\"leaf\",\"cat\":\"syndrome\"},")
                .append("{\"i\":6,\"kind\":\"leaf\",\"cat\":\"syndrome\"},")
                .append("{\"i\":7,\"kind\":\"section\",\"cat\":\"care\"},")
                .append("{\"i\":8,\"kind\":\"disease\",\"cat\":\"\"}]\n\n");

        sb.append("【输出格式】\n");
        sb.append("只输出一个 JSON 数组，不要解释文字，不要 markdown 代码块。\n");
        sb.append("每个元素三个字段：i（标题序号，整数）、kind（disease/section/leaf）、cat（编码字符串，可为空）。\n");
        sb.append("必须为本次给出的每一条都输出一个元素，序号不得遗漏、不得超出范围。\n\n");

        sb.append("现在分析这 ").append(to - from).append(" 条：\n");
        for (int i = from; i < to; i++) {
            sb.append(i).append(" | ").append(titles.get(i)).append('\n');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ 解析与校验

    private Map<Integer, KbSplitter.TocMark> parse(String raw, int from, int to, List<KbCategory> cats) {
        Map<Integer, KbSplitter.TocMark> out = new LinkedHashMap<>();
        if (!StringUtils.hasText(raw)) {
            return out;
        }
        Set<String> codes = new LinkedHashSet<>();
        for (KbCategory c : cats) {
            if (c.getCode() != null) {
                codes.add(c.getCode());
            }
        }

        // 模型可能包了 ```json ``` 或前后带话，只取第一个 [ 到最后一个 ]
        String s = raw.trim();
        int a = s.indexOf('[');
        int b = s.lastIndexOf(']');
        if (a < 0 || b <= a) {
            return out;
        }
        s = s.substring(a, b + 1);

        try {
            JsonNode arr = json.readTree(s);
            if (!arr.isArray()) {
                return out;
            }
            for (JsonNode n : arr) {
                int i = n.path("i").asInt(-1);
                // 越界视为无效：模型多给或少给一条，都不能打乱标题与正文的对应关系
                if (i < from || i >= to) {
                    continue;
                }
                String kind = n.path("kind").asText("").trim();
                if (!"disease".equals(kind) && !"section".equals(kind) && !"leaf".equals(kind)) {
                    continue;
                }
                String cat = n.path("cat").asText("").trim();
                if (!cat.isEmpty() && !codes.contains(cat)) {
                    cat = "";   // 白名单外：丢弃分类，保留 kind
                }
                out.put(i, new KbSplitter.TocMark(kind, cat));
            }
        } catch (Exception ignored) {
            // 解析不了就当没标，整批退回规则，不重试
        }
        return out;
    }
}
