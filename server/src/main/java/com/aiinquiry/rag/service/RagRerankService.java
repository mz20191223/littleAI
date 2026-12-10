package com.aiinquiry.rag.service;

import com.aiinquiry.agent.llm.LlmClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 重排：召回回答「哪几段可能相关」，重排回答「哪一段真的在讲患者说的这件事」。
 *
 * <p><b>为什么召回的分数不能直接当结论</b>：融合分是 RRF，只由两路的名次决定，
 * 一个字的差别和整段语义的差别在它眼里是一样的；稠密那一路算的是整句的向量距离，
 * 讲调护的片段和讲辨证的片段对它来说都可能「像」。所以必须再排一次。
 *
 * <p><b>两段式</b>：
 * <ol>
 *   <li>粗排（本地，零成本，可逐项复核）：融合名次 + 原话实词命中 + 知识类型先验</li>
 *   <li>精排（模型，只看粗排留下的十来条）：读标题和开头，判断「这段描述的情况和患者说的像不像」</li>
 * </ol>
 *
 * <p><b>重排不产生新事实</b>：模型只被允许输出召回池里已有的编号，输出池外的编号一律丢弃；
 * 池内但它没提名的按粗排顺序补在后面。理由只入档，不参与任何判定。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagRerankService {

    /**
     * 精排最多喂给模型几条：再多它就开始凭标题瞎猜，且提示词会顶到两千字以上。
     *
     * <p>public 是为了让调用方（问诊引擎）在溯源里区分「被重排筛掉」和
     * 「粗排太靠后、根本没送去重排」—— 这两种看着都是「没留下」，改法却相反。
     */
    public static final int LLM_MAX = 8;

    /** 每条片段给模型看的正文长度。开头一两句基本就能看出这段在讲什么 */
    private static final int SNIPPET = 180;

    private final RagSearchService searchService;
    private final LlmClient llm;
    private final ObjectMapper json = new ObjectMapper();

    /**
     * 召回 + 重排，一次给全。
     *
     * @param query   患者原话
     * @param topK    最终要几条
     * @param coarse  召回取几条来粗排（建议 topK 的 3~4 倍）
     * @param useLlm  是否让模型精排。关掉只做本地粗排，用于对比和降级
     */
    public Result retrieve(String query, int topK, int coarse, boolean useLlm) {
        return retrieve(query, topK, coarse, useLlm, null);
    }

    /**
     * @param baseIds 限定只在这几个病库里召回，null / 空 = 全库。
     *                「命中部位后收窄」走这个口子：患者说脚，只在讲足的那二十几个病里找，
     *                否则「不舒」两个字会把不寐、胃痞、心悸一起捞进来
     */
    public Result retrieve(String query, int topK, int coarse, boolean useLlm, List<Long> baseIds) {
        long t0 = System.currentTimeMillis();
        int k = Math.max(1, Math.min(topK, 20));
        int c = Math.max(k, Math.min(coarse, 40));

        RagSearchService.SearchResult sr = searchService.search(query, c, null, baseIds, 30);
        List<Ranked> ranked = coarseRank(query, sr.items());
        List<Ranked> reranked = ranked;
        List<Ranked> rejected = List.of();
        String note = "";
        String llmPrompt = "";
        String llmRaw = "";
        long llmMs = 0;
        int llmPt = -1;
        int llmCt = -1;
        if (useLlm && !ranked.isEmpty()) {
            long l0 = System.currentTimeMillis();
            RerankOutcome out = llmRank(query, ranked);
            reranked = out.list();
            rejected = out.rejected();
            note = out.note();
            llmPrompt = out.prompt();
            llmRaw = out.raw();
            llmPt = out.pt();
            llmCt = out.ct();
            llmMs = System.currentTimeMillis() - l0;
        }

        List<Ranked> top = reranked.subList(0, Math.min(k, reranked.size()));
        // matched：模型精排后一条都没留下 = 资料库里没有在讲这件事的段落。
        // 这个 false 是结论的一部分，下游必须当「认不出」处理，不许从 rejected 里捡一条凑数。
        boolean matched = !useLlm || !reranked.isEmpty();
        // 第三个列表给的是**粗排全序**（召回池整池），不是重排结果：
        // 溯源要能回答「召回了什么」，只给留下那几条等于把问题藏起来。
        // 重排结果从 items（前 k 条）+ llmRank（重排给的名次）反推。
        return new Result(query, useLlm, matched, sr.bm25Used(), sr.matchedTerms(),
                sr.items().size(), top, ranked, reranked, rejected, note, llmPrompt, llmRaw, llmMs,
                llmPt, llmCt, System.currentTimeMillis() - t0);
    }

    // ================================================================ 粗排

    /**
     * 粗排四个信号：{@code 0.40 × 融合分 + 0.20 × 原话实词命中 + 0.20 × 类型先验 + 0.20 × 主题集中度}。
     *
     * <p>权重不是调出来的，是按「这路信号的可靠程度」定的：融合分来自两路真实召回（最可靠，
     * 给四成）；实词命中会被同义说法绕过（「肚子」对不上「胃脘」），只剩两成；
     * 类型先验和主题集中都是常识排序，各两成。
     *
     * <p>实测「我肚子不舒服」时实词命中是 <b>0.00</b> —— 三成腹痛片段排在前面靠的是另外三项，
     * 不是字面。看溯源时别把「分数高」误读成「字面像」。
     */
    private List<Ranked> coarseRank(String query, List<RagSearchService.Item> items) {
        if (items.isEmpty()) {
            return List.of();
        }
        List<String> terms = contentTerms(query);
        double maxScore = items.stream().mapToDouble(RagSearchService.Item::score).max().orElse(1);
        if (maxScore <= 0) {
            maxScore = 1;
        }
        // 同一本病（同一个 baseId）在召回池里被捞到几次。教材一本病有概述/病因/辨证/调护好几节，
        // 主题真的对得上时往往不止一条被捞上来；只捞到一条的多半是字面巧合（「情志不舒」被
        // 「肚子不舒服」的「不舒」带上来的那种）。这是池内自洽的信号，不需要任何外部词表。
        Map<Long, Integer> support = new LinkedHashMap<>();
        for (RagSearchService.Item it : items) {
            if (it.baseId() != null) {
                support.merge(it.baseId(), 1, Integer::sum);
            }
        }
        int maxSupport = support.values().stream().mapToInt(Integer::intValue).max().orElse(1);

        List<Ranked> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            RagSearchService.Item it = items.get(i);
            String text = (it.title() == null ? "" : it.title()) + " "
                    + (it.sectionPath() == null ? "" : it.sectionPath()) + " "
                    + (it.partText() == null ? it.fullText() : it.partText());
            double hit = hitRatio(terms, text);
            double prior = catPrior(it.categoryName());
            double rrf = it.score() / maxScore;
            double topic = it.baseId() == null ? 0 : (double) support.get(it.baseId()) / maxSupport;
            double score = 0.40 * rrf + 0.20 * hit + 0.20 * prior + 0.20 * topic;
            out.add(new Ranked(it.chunkId(), i + 1, it.title(), it.sectionPath(),
                    it.categoryName(), it.baseId(), it.baseName(),
                    it.partText() == null ? it.fullText() : it.partText(),
                    it.fullText(), round(rrf), round(hit), round(prior), round(topic),
                    round(score), null, it.denseRank(), it.bm25Rank()));
        }
        out.sort(Comparator.comparingDouble(Ranked::coarseScore).reversed());
        return out;
    }

    /**
     * 知识类型先验：认「这话说的是什么病/什么症状」，先看概述和诊断依据 ——
     * 教材在这两栏才写「X 是指……」这种定义句，定义句正是把患者口语接回术语的桥。
     * 调护、预防栏里全是生活起居，对认症状没用，给最低分。
     */
    private static double catPrior(String cat) {
        if (!StringUtils.hasText(cat)) {
            return 0.6;
        }
        if (cat.contains("概述") || cat.contains("诊断") || cat.contains("定义")) {
            return 1.0;
        }
        if (cat.contains("鉴别") || cat.contains("辨证") || cat.contains("证候")) {
            return 0.85;
        }
        if (cat.contains("病因") || cat.contains("病机")) {
            return 0.8;
        }
        if (cat.contains("调护") || cat.contains("预防") || cat.contains("宜忌")) {
            return 0.3;
        }
        return 0.6;
    }

    /**
     * 原话里的实词。
     *
     * <p><b>下面那张停用词表是手写在代码里的，不是库里的、也不是配置</b> ——
     * 四项信号里只有「主题集中」完全不依赖人编词表（它只数条数），
     * 「实词命中」这一项恰恰靠这张表，改它要改代码重新部署。
     *
     * <p>只删虚词和口头衬字，<b>不删「不 / 没 / 无」</b> —— 重排看的是「讲的是不是同一件事」，
     * 把「不疼」削成「疼」会让它去命中讲疼痛的片段，正好反了。
     *
     * <p>不做分词：切错的代价比不切大（「肚子不舒服」被切成「肚子 / 舒服」就丢掉了否定）。
     * 整段留 2~6 字，再补一层 2-gram 兜底，见 {@link #hitRatio}。
     */
    static List<String> contentTerms(String query) {
        if (!StringUtils.hasText(query)) {
            return List.of();
        }
        String s = query;
        // 长词先删，否则「最近」删掉了「近」还在，「老是」删掉了「老」还在
        String[] stop = {"最近", "这几", "老是", "总是", "感觉", "觉得", "特别", "比较", "有点", "一些",
                "什么", "怎么", "这个", "那个", "现在", "然后", "而且", "因为", "所以", "就是", "一直",
                "我", "你", "他", "她", "的", "了", "是", "在", "和", "也", "又", "还", "都", "很", "太",
                "这", "那", "个", "吧", "呢", "啊", "吗", "呀", "着", "过", "有", "去", "来"};
        for (String w : stop) {
            s = s.replace(w, " ");
        }
        List<String> out = new ArrayList<>();
        for (String part : s.split("[^\\u4e00-\\u9fff]+")) {
            String p = part.trim();
            if (p.length() >= 2 && !out.contains(p)) {
                out.add(p);
            }
        }
        return out;
    }

    /**
     * 命中率：整段出现在片段里算满，否则退到 2-gram 看字面挨得多近。
     *
     * <p>「肚子不舒服」在教材里写作「腹部疼痛」，整段不会命中，2-gram 也只中「肚子」一个 ——
     * 这正是字面信号的极限，也是必须让模型精排的原因。
     */
    private static double hitRatio(List<String> terms, String text) {
        if (terms.isEmpty() || !StringUtils.hasText(text)) {
            return 0;
        }
        double sum = 0;
        for (String t : terms) {
            if (text.contains(t)) {
                sum += 1;
            } else if (t.length() >= 4) {
                int grams = 0;
                int hit = 0;
                for (int i = 0; i + 2 <= t.length(); i++) {
                    grams++;
                    if (text.contains(t.substring(i, i + 2))) {
                        hit++;
                    }
                }
                sum += grams == 0 ? 0 : (double) hit / grams;
            }
        }
        return Math.min(1, sum / terms.size());
    }

    // ================================================================ 精排

    private RerankOutcome llmRank(String query, List<Ranked> coarse) {
        List<Ranked> pool = coarse.subList(0, Math.min(LLM_MAX, coarse.size()));
        StringBuilder sb = new StringBuilder();
        for (Ranked r : pool) {
            sb.append('[').append(r.chunkId()).append("] ")
                    .append(nullToEmpty(r.baseName())).append(" / ")
                    .append(nullToEmpty(r.title()));
            if (StringUtils.hasText(r.sectionPath())) {
                sb.append(" · ").append(r.sectionPath());
            }
            sb.append("（").append(nullToEmpty(r.categoryName())).append("）\n")
                    .append(snippet(r.partText())).append("\n\n");
        }
        String prompt = """
                你是医学资料的检索重排器。患者原话：「%s」
                下面是初步召回的 %d 段教材片段。你的任务不是全都留下，而是挑出**真正在讲患者说的这件事**的片段，
                按贴合程度从高到低排。讲别的病、别的部位、只有生活调护的，一律不要。

                判断标准是「这段内容能不能解释患者这句话」，不是「有没有出现相同的字」。
                字面像但讲的是另一回事（比如患者说肚子不舒服，片段却在讲情志不舒），不算。
                这些片段讲的全是别的事、患者说的这种情况一段都没有，就返回空数组 —— 那是正常结果，
                说明资料库里缺这一块，比硬凑一段上去有用。

                只看片段内容，不要推测患者没说的东西。

                【片段】
                %s
                【输出格式】
                {"keep":[编号,编号,...],"why":"一句话说清留下的第一条为什么最贴；一条都不留就说明缺什么"}
                编号必须来自上面方括号里的数字，不许编。""".formatted(query, pool.size(), sb.toString());

        String raw;
        int pt;
        int ct;
        try {
            // 用量单独取：重排这一趟的提示词塞着整段候选片段，通常是整条链路最贵的一次调用，
            // 不记下来「成本降不下来」就永远说不清花在哪
            LlmClient.Reply reply = llm.chatWithUsage(prompt, null, BigDecimal.ZERO, 300);
            raw = reply.text();
            pt = reply.usage().promptTokens();
            ct = reply.usage().completionTokens();
        } catch (Exception e) {
            log.warn("重排调模型失败，退回粗排：{}", e.getMessage());
            return new RerankOutcome(coarse, List.of(),
                    "重排这一步没跑起来（" + e.getMessage() + "），按粗排顺序往下走", prompt,
                    "（调用失败：" + e.getMessage() + "）", -1, -1);
        }
        JsonNode node = parse(raw);
        JsonNode arr = node == null ? null
                : (node.path("keep").isArray() ? node.path("keep") : node.path("order"));
        if (arr == null || !arr.isArray()) {
            return new RerankOutcome(coarse, List.of(), "重排返回解析不了，按粗排顺序。原文：" + brief(raw),
                    prompt, raw, pt, ct);
        }

        Map<Long, Ranked> byId = new LinkedHashMap<>();
        pool.forEach(r -> byId.put(r.chunkId(), r));
        List<Ranked> ordered = new ArrayList<>();
        Set<Long> used = new HashSet<>();
        int dropped = 0;
        for (JsonNode n : arr) {
            long id = n.asLong(-1);
            Ranked r = byId.get(id);
            if (r == null) {
                dropped++;          // 池外编号：模型编的，丢掉
                continue;
            }
            if (used.add(id)) {
                ordered.add(r.withLlmRank(ordered.size() + 1));
            }
        }
        // 模型没留下的就是它判为不相干的，不再补回来 —— 补回来等于「重排了但没筛」，
        // 池里那些字面像、讲的却是别的病的片段照样会喂给下游。
        List<Ranked> rejected = new ArrayList<>();
        for (Ranked r : coarse) {
            if (!used.contains(r.chunkId())) {
                rejected.add(r);
            }
        }
        String why = node == null ? "" : node.path("why").asText("");
        // 文案口径：模型筛这一段一律叫「重排」，本地打分那一段叫「粗排」。
        // 别在这里写「精排」—— 界面上同一件事两个名字，看的人会以为是两个步骤。
        String note = ordered.isEmpty()
                ? "重排判定：召回池里没有一段在讲患者说的这件事"
                  + (StringUtils.hasText(why) ? "（" + why + "）" : "") + "。资料库缺这一块"
                : "重排留下 " + ordered.size() + " 条" + (dropped > 0 ? "，丢弃池外编号 " + dropped + " 个" : "")
                  + (StringUtils.hasText(why) ? "。理由：" + why : "");
        return new RerankOutcome(ordered, rejected, note, prompt, raw, pt, ct);
    }

    private static String snippet(String text) {
        if (!StringUtils.hasText(text)) {
            return "（空）";
        }
        String one = text.replaceAll("\\s+", " ").trim();
        return one.length() <= SNIPPET ? one : one.substring(0, SNIPPET) + "…";
    }

    private JsonNode parse(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        int a = raw.indexOf('{');
        int b = raw.lastIndexOf('}');
        if (a < 0 || b <= a) {
            return null;
        }
        try {
            return json.readTree(raw.substring(a, b + 1));
        } catch (Exception e) {
            return null;
        }
    }

    private static String brief(String s) {
        if (!StringUtils.hasText(s)) {
            return "（空）";
        }
        String one = s.replaceAll("\\s+", " ");
        return one.length() <= 120 ? one : one.substring(0, 120) + "…";
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    // ================================================================ 结构

    /**
     * 一条被排过序的片段。
     *
     * @param recallRank 召回时的名次（融合后）
     * @param rrf        融合分归一化到 0~1
     * @param termHit    原话实词命中率
     * @param catPrior   知识类型先验
     * @param coarseScore 粗排总分
     * @param llmRank    精排名次；null = 没进精排池
     * @param denseRank  稠密（向量）那一路的名次；null = 这一路没捞到它
     * @param bm25Rank   关键词（BM25）那一路的名次；null = 这一路没捞到它
     *
     * <p>两路名次必须分开留：融合分只给「合起来排第几」，看不出这条是谁带进来的。
     * 实测「我肚子不舒服」时，噪聲（不寐、胃痞、心悸）全是 BM25 那一路 <b>独占</b>的，
     * 稠密那一路一条噪声都没有 —— 只看融合分是发现不了这件事的。
     */
    public record Ranked(long chunkId, int recallRank, String title, String sectionPath,
                         String categoryName, Long baseId, String baseName,
                         String partText, String fullText,
                         double rrf, double termHit, double catPrior, double topicSupport,
                         double coarseScore, Integer llmRank,
                         Integer denseRank, Integer bm25Rank) {
        Ranked withLlmRank(int r) {
            return new Ranked(chunkId, recallRank, title, sectionPath, categoryName, baseId, baseName,
                    partText, fullText, rrf, termHit, catPrior, topicSupport, coarseScore, r,
                    denseRank, bm25Rank);
        }
    }

    public record Result(String query, boolean llmUsed, boolean matched,
                         boolean bm25Used, List<String> matchedTerms,
                         int recalled, List<Ranked> items, List<Ranked> coarseOrder,
                         List<Ranked> rerankedOrder, List<Ranked> rejected, String note,
                         String llmPrompt, String llmRaw, long llmMs,
                         int llmPromptTokens, int llmCompletionTokens, long elapsedMs) {
    }

    /**
     * @param prompt 发出去的完整提示词 @param raw 模型原始返回，都要留给溯源用
     * @param pt     精排这次调用的输入 token；-1 = 没调用 / 服务商没返回
     * @param ct     精排这次调用的输出 token；-1 = 同上
     */
    private record RerankOutcome(List<Ranked> list, List<Ranked> rejected, String note,
                                 String prompt, String raw, int pt, int ct) {
    }
}
