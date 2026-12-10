package com.aiinquiry.kb.support;

import com.aiinquiry.kb.entity.KbCategory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 切片器：只按文档结构找标题，疾病与知识类型由外部标注（模型）决定，规则只做兜底。
 *
 * <p><b>为什么不再用「第X节 病名」认疾病</b>：那是某一本书的排版记号。
 * 换成「01 头痛」「一、头痛」「头痛（上）」就静默失效 —— 不报错，只是整本书归进一个库。
 * 现在疾病边界来自 {@link KbTocClassifier} 的标注（它看的是标题内容，不是排版），
 * 只有模型不可用时才退回「第X节」这条老规则。
 *
 * <p><b>标题怎么找</b>：纯文本没有字号信息，只能靠形态：
 * 带编号前缀（第X节 / 一、 / 1. / (1) / ①）、被【】包裹、短行无句读且前有空行或行首缩进。
 * 宁可多认 —— 多认的顶多多一条待归类，漏认的内容会直接消失。
 *
 * <p>认不出类型的片子不丢，照样产出、categoryId 为空，等人工在审核台归类。
 * 丢掉等于内容消失，留着只是没人用，两者的代价差得很远。
 */
public final class KbSplitter {

    private KbSplitter() {
    }

    /** 一片。categoryId 为空 = 没认出类型，需人工归类；disease 为空 = 没识别出疾病。 */
    public record Piece(String disease,
                        String chapter,
                        Integer categoryId,
                        String categoryName,
                        String content,
                        String hint,
                        String sectionPath,
                        int charCount) {
    }

    /**
     * @param pieces    切片
     * @param diseases  按出现顺序排好的疾病名（服务层拿它去建/找知识库）
     * @param warnings  需要让人知道的问题
     */
    public record Result(List<Piece> pieces, List<String> diseases, List<String> warnings) {
    }

    /**
     * 一个标题的标注。
     *
     * @param kind disease（疾病名）/ section（栏目）/ leaf（条文、证型）
     * @param cat  知识类型编码，空 = 没套上，交给规则判
     */
    public record TocMark(String kind, String cat) {
    }

    // ------------------------------------------------------------ 内置类型的标题关键词（兜底）

    /**
     * 内置知识类型 → 标题关键词。顺序有讲究：从最具体的往最宽泛排，
     * 「鉴别诊断」必须先于「诊断」命中，否则会被归成诊断内容。
     */
    private static final Map<String, String[]> KEYWORDS = new LinkedHashMap<>();

    static {
        KEYWORDS.put("redflag", new String[]{"危险", "急症", "重症", "变证", "警示", "抢救"});
        KEYWORDS.put("care", new String[]{"调护", "预防", "护理", "调摄", "宜忌", "康复", "饮食调"});
        KEYWORDS.put("differential", new String[]{"鉴别", "类证", "病证鉴别"});
        KEYWORDS.put("department", new String[]{"科室", "就诊", "转诊", "专科"});
        KEYWORDS.put("diagnosis", new String[]{"诊断", "诊查", "检查", "诊断依据"});
        KEYWORDS.put("syndrome", new String[]{"辨证论治", "证治分类", "分证论治", "辨证要点",
                "治疗原则", "证型", "证候", "辨证分型"});
        KEYWORDS.put("overview", new String[]{"概述", "定义", "范围", "源流", "沿革",
                "病因病机", "病因", "病机", "转归", "预后"});
    }

    /**
     * 栏目名 → 分类名的候选叫法。
     *
     * <p>为什么需要它：客户自建分类的 code 是 {@code cat_11} 这种编号，
     * 跟 {@link #KEYWORDS} 的内置 code（diagnosis / care …）对不上，关键词表整段空转，
     * 结果「【辨证论治】」底下的九个证型、「（一）诊断」全部落成未匹配。
     * 而分类**名字**是人看得懂的、也是稳定的，所以这里按名字反查。
     *
     * <p>顺序有讲究，从最具体往最宽泛排：「鉴别」必须先于「诊断」，
     * 否则「（二）鉴别诊断」会被吞成诊断内容。
     */
    private static final Map<String, String[]> SECTION_NAMES = new LinkedHashMap<>();

    static {
        SECTION_NAMES.put("鉴别", new String[]{"鉴别要点", "鉴别诊断", "鉴别"});
        SECTION_NAMES.put("辨证要点", new String[]{"鉴别要点", "辨证要点"});
        SECTION_NAMES.put("临证要点", new String[]{"鉴别要点", "临证要点"});
        SECTION_NAMES.put("辨治备要", new String[]{"鉴别要点", "辨治备要"});
        SECTION_NAMES.put("诊断", new String[]{"诊断内容", "诊断依据", "诊断"});
        SECTION_NAMES.put("辨证论治", new String[]{"证型表现", "证候表现", "辨证论治", "证治分类"});
        SECTION_NAMES.put("证治分类", new String[]{"证型表现", "证候表现", "辨证论治", "证治分类"});
        SECTION_NAMES.put("分证论治", new String[]{"证型表现", "证候表现", "辨证论治", "证治分类"});
        SECTION_NAMES.put("治法", new String[]{"治法方药", "治法", "方药"});
        SECTION_NAMES.put("方药", new String[]{"治法方药", "治法", "方药"});
        SECTION_NAMES.put("调护", new String[]{"调护预防", "预防调护", "调护", "护理"});
        SECTION_NAMES.put("预防", new String[]{"调护预防", "预防调护", "预防", "护理"});
        SECTION_NAMES.put("病因病机", new String[]{"病因病机", "病因", "病机"});
        SECTION_NAMES.put("病因", new String[]{"病因病机", "病因"});
        SECTION_NAMES.put("病机", new String[]{"病因病机", "病机"});
        SECTION_NAMES.put("小结", new String[]{"小结", "总结"});
        SECTION_NAMES.put("名医经验", new String[]{"名医经验", "医案"});
        SECTION_NAMES.put("古籍", new String[]{"古籍摘要", "古籍"});
        SECTION_NAMES.put("文献", new String[]{"文献推介", "参考文献", "文献"});
        SECTION_NAMES.put("科室", new String[]{"科室归属", "科室"});
        SECTION_NAMES.put("概述", new String[]{"疾病概述", "概述"});
        SECTION_NAMES.put("源流", new String[]{"疾病概述", "概述"});
        SECTION_NAMES.put("沿革", new String[]{"疾病概述", "概述"});
    }

    /** 章标题：「第三章 脑系病证」—— 只进章节路径，不当疾病 */
    private static final Pattern CHA = Pattern.compile("^第[一二三四五六七八九十百零]+章[\\s　:：、]*\\S.*$");

    /** 节标题：「第一节 头痛」—— 仅作模型不可用时的兜底 */
    private static final Pattern SEC = Pattern.compile("^第[一二三四五六七八九十百零]+节[\\s　:：、]*\\S.*$");

    /** 带编号的标题行：「一、」「1.」「1.1」「(1)」「（一）」「①」 */
    private static final Pattern NUMBERED = Pattern.compile(
            "^(?:[一二三四五六七八九十百]+[、.．]" +
            "|\\d{1,2}(?:\\.\\d{1,2})*[、.．]?" +
            "|\\(\\d{1,2}\\)|（\\d{1,2}）" +
            "|[①②③④⑤⑥⑦⑧⑨⑩])");

    /** 用「节」当疾病边界时，这些不算疾病（是书的通用栏目） */
    private static final List<String> NOT_DISEASE = List.of(
            "概述", "前言", "绪论", "目录", "附录", "参考文献", "索引", "凡例", "编写说明");

    /** 标题候选的上限。超过就只留带编号的 —— 教材的分级标题必然带编号 */
    private static final int MAX_HEADINGS = 600;

    // ------------------------------------------------------------ 对外：只扫标题（给模型用）

    /**
     * 扫出标题清单，下标与 {@link #split} 内部的标题序号严格一致。
     * 服务层拿它去问模型，再把标注传回 split —— 两次扫的必须是同一批位置。
     */
    public static List<String> scanTitles(String text) {
        List<String> out = new ArrayList<>();
        for (Head h : scanHeads(normalize(text))) {
            out.add(h.title());
        }
        return out;
    }

    // ------------------------------------------------------------ 对外：切分

    /** 不调模型的切分：疾病靠「第X节」规则，类型靠关键词 —— 只在模型不可用时走这条路 */
    public static Result split(String text, List<KbCategory> cats, int maxChars, int minChars) {
        return split(text, cats, maxChars, minChars, null);
    }

    /**
     * @param marks 标题序号 → 标注；null 或空表示模型没给，全部走规则豆底
     */
    public static Result split(String text, List<KbCategory> cats, int maxChars, int minChars,
                               Map<Integer, TocMark> marks) {
        List<String> warnings = new ArrayList<>();
        String body = normalize(text);
        if (body.isBlank()) {
            return new Result(List.of(), List.of(), List.of("正文为空，没有可切的内容"));
        }
        int max = Math.max(200, maxChars);
        int min = Math.max(10, Math.min(minChars, max / 2));

        Map<String, KbCategory> byCode = new LinkedHashMap<>();
        for (KbCategory c : cats) {
            if (c.getCode() != null) {
                byCode.put(c.getCode(), c);
            }
        }

        List<Head> heads = scanHeads(body);
        if (heads.isEmpty()) {
            List<Piece> only = new ArrayList<>();
            for (String s : splitByLength(text.strip(), max)) {
                only.add(new Piece(null, null, null, null, s,
                        "整篇没有可识别的标题", null, count(s)));
            }
            warnings.add("这篇文档没有可识别的标题行（段落短句、无编号），全部内容按字数切分并归到一个库");
            return new Result(only, List.of(), warnings);
        }

        Map<Integer, TocMark> use = marks == null ? Map.of() : marks;
        int markedDisease = 0;
        for (TocMark m : use.values()) {
            if ("disease".equals(m.kind())) {
                markedDisease++;
            }
        }
        boolean modelGaveDisease = markedDisease > 0;

        List<Piece> all = new ArrayList<>();
        List<String> diseases = new ArrayList<>();
        String curChapter = null;
        String curDisease = null;
        String curGroup = null;
        Integer ctxCat = null;
        String ctxCatName = null;
        int byModel = 0;
        int byRule = 0;
        int untyped = 0;

        for (int i = 0; i < heads.size(); i++) {
            Head h = heads.get(i);
            int to = (i + 1 < heads.size()) ? heads.get(i + 1).start() : body.length();
            String raw = body.substring(h.start(), to).strip();
            String inner = raw.substring(Math.min(h.title().length(), raw.length())).strip();
            raw = raw.replaceFirst("^#{1,3}[\\s\u3000]*", "");
            TocMark m = use.get(i);

            // ---- 章：只进路径
            if (CHA.matcher(h.title()).matches()) {
                curChapter = h.title();
                continue;
            }

            // ---- 疾病：模型标的优先，模型一个都没标时退回「第X节」
            String markedDiseaseName = null;
            if (m != null && "disease".equals(m.kind())) {
                markedDiseaseName = cleanTitle(h.title());
            } else if (!modelGaveDisease && SEC.matcher(h.title()).matches()) {
                markedDiseaseName = cleanTitle(h.title());
            }
            if (markedDiseaseName != null && !markedDiseaseName.isBlank()
                    && !NOT_DISEASE.contains(markedDiseaseName)) {
                if (!markedDiseaseName.equals(curDisease)) {
                    curDisease = markedDiseaseName;
                    curGroup = null;
                    ctxCat = null;
                    ctxCatName = null;
                }
                if (!diseases.contains(curDisease)) {
                    diseases.add(curDisease);
                }
            }

            // ---- 没有正文的标题：只当路径（「1.外感头痛」这类分组）
            if (count(inner) < 12) {
                if (markedDiseaseName == null) {
                    curGroup = cleanTitle(h.title());
                }
                continue;
            }

            // ---- 知识类型：模型 → 关键词 → 继承上文
            Integer cat = null;
            String catName = null;
            boolean fromModel = false;
            if (m != null && m.cat() != null && !m.cat().isBlank()) {
                KbCategory c = byCode.get(m.cat());
                if (c != null) {
                    cat = c.getId();
                    catName = c.getName();
                    fromModel = true;
                }
            }
            if (cat == null) {
                KbCategory c = matchCategory(h.title(), cats, byCode);
                if (c != null) {
                    cat = c.getId();
                    catName = c.getName();
                }
            }
            if (cat != null) {
                ctxCat = cat;
                ctxCatName = catName;
            } else {
                // 「(1) 风寒外束」这种：叫不出类型，但它在「辨证论治」区域里
                cat = ctxCat;
                catName = ctxCatName;
            }
            if (cat == null) {
                untyped++;
            } else if (fromModel) {
                byModel++;
            } else {
                byRule++;
            }

            String path = joinPath(curChapter, curDisease, curGroup, cleanTitle(h.title()));
            String hint = "标题「" + h.title() + "」" + (fromModel ? "（模型归类）" : (cat == null ? "" : "（按关键词）"));
            for (String s : splitByLength(raw, max)) {
                all.add(new Piece(curDisease, curChapter, cat, catName, s, hint, path, count(s)));
            }
        }

        if (all.isEmpty()) {
            for (String s : splitByLength(text.strip(), max)) {
                all.add(new Piece(null, null, null, null, s,
                        "标题下都没有正文", null, count(s)));
            }
            warnings.add("标题都识别到了，但标题下面没有正文，已按字数整篇切开");
            return new Result(all, diseases, warnings);
        }

        List<Piece> merged = mergeShort(all, min, max);

        if (diseases.isEmpty()) {
            warnings.add("没有识别出疾病名。全部内容会归到「文档标题」这一个知识库里，"
                    + "可在「知识库」页手工改名，或改完标题后重新解析");
        } else {
            warnings.add((modelGaveDisease ? "模型识别出 " : "按「第X节」识别出 ") + diseases.size()
                    + " 个疾病：" + String.join("、", diseases));
        }
        if (untyped > 0) {
            warnings.add(untyped + " 处内容没落上知识类型，需在审核台归类");
        }
        if (modelGaveDisease || byModel > 0) {
            warnings.add("模型归类：判出类型 " + byModel + " 处，按关键词判定 " + byRule + " 处");
        }
        return new Result(merged, diseases, warnings);
    }

    // ------------------------------------------------------------ 标题探测

    /** 全文里的一个标题位置 */
    private record Head(int start, String title) {
    }

    /** 按行扫标题。多认不丢内容，漏认才会导致材料消失，所以条件放宽，靠上限兜底 */
    private static List<Head> scanHeads(String body) {
        List<Head> out = new ArrayList<>();
        int pos = 0;
        String prev = "";
        boolean first = true;
        for (String ln : body.split("\n", -1)) {
            String t = ln.strip();
            if (!t.isEmpty() && looksLikeTitle(t, ln, prev, first)) {
                out.add(new Head(pos, t));
            }
            if (!t.isEmpty()) {
                prev = t;
                first = false;
            }
            pos += ln.length() + 1;
        }
        if (out.size() > MAX_HEADINGS) {
            // 带 # 的是排版确认过的标题，一条都不能丢；只对靠文本形态猜出来的候选做上限
            List<Head> kept = new ArrayList<>();
            for (Head h : out) {
                if (h.title().startsWith("#")) {
                    kept.add(h);
                }
            }
            for (Head h : out) {
                if (kept.size() >= MAX_HEADINGS) {
                    break;
                }
                if (kept.contains(h)) {
                    continue;
                }
                String s = h.title();
                if (NUMBERED.matcher(s).find() || CHA.matcher(s).matches() || SEC.matcher(s).matches()
                        || s.matches("^【[^】]{1,20}】$")) {
                    kept.add(h);
                }
            }
            if (!kept.isEmpty()) {
                kept.sort(Comparator.comparingInt(Head::start));
                return kept;
            }
        }
        return out;
    }

    private static boolean looksLikeTitle(String t, String rawLine, String prev, boolean first) {
        // 提取阶段按字号/样式打过 # 的，是文档自己承认的标题，不再靠排版猜
        if (t.startsWith("#")) {
            return true;
        }
        if (t.length() > 40) {
            return false;
        }
        if (CHA.matcher(t).matches() || SEC.matcher(t).matches()) {
            return true;
        }
        // 以句末标点收尾的长句一定是正文
        if (t.length() > 15 && (t.endsWith("。") || t.endsWith("；") || t.endsWith("，"))) {
            return false;
        }
        if (t.matches("^【[^】]{1,20}】$")) {
            return true;
        }
        if (!hasSentencePunct(t) && NUMBERED.matcher(t).find()) {
            return true;
        }
        // 短行、无句读，且行首有缩进或前一行是空行 —— 排版上的标题通常这样
        if (t.length() <= 20 && !hasSentencePunct(t)) {
            boolean indented = rawLine.length() > t.length()
                    && (rawLine.startsWith(" ") || rawLine.startsWith("　"));
            return indented || prev.isEmpty() || first;
        }
        return false;
    }

    /** 「第一节 头痛」→「头痛」；「1.2 风寒外束」→「风寒外束」；去掉编号、markdown 井号和后续标点 */
    static String cleanTitle(String title) {
        String s = title.replaceFirst("^#{1,6}[\\s　]*", "");
        s = s.replaceFirst("^第[一二三四五六七八九十百零]+[章节][\\s　:：、]*", "");
        s = s.replaceFirst("^[一二三四五六七八九十百]+[、.．][\\s　]*", "");
        s = s.replaceFirst("^\\d{1,2}(?:\\.\\d{1,2})*[、.．]?[\\s　]*", "");
        s = s.replaceFirst("^[\\(（]\\d{1,2}[\\)）][\\s　]*", "");
        // 「（一）诊断」这种中文序号：教材的二级栏目全这么写，不去掉的话
        // 「（一）诊断」跟分类名「诊断内容」永远对不上，整节落成未匹配
        s = s.replaceFirst("^[\\(（][一二三四五六七八九十]{1,3}[\\)）][\\s　]*", "");
        s = s.replaceFirst("^[①②③④⑤⑥⑦⑧⑨⑩][\\s　]*", "");
        s = s.strip();
        // 书名体例里疾病名后面常跟空格和非病名说明，取第一个空格前的部分
        int cut = s.length();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '　') {
                cut = i;
                break;
            }
        }
        return s.substring(0, cut).strip();
    }

    /**
     * 一次归类的结果。
     *
     * <p>{@code type} 说明「凭什么归到这一类」，是事后唯一能复核的东西 ——
     * 归错了要能看出是「名字一样」还是「猜的」。
     */
    public record CategoryHit(KbCategory category, String type) {

        /** 分类名完全相同 */
        public static final String EXACT = "exact";
        /** 同一组字、词序不同：「预防调护」对「调护预防」 */
        public static final String SAME = "same";
        /** 命中内置关键词表 */
        public static final String KEYWORD = "keyword";
        /** 标题里含分类名：「辨治备要」里含「辨治」 */
        public static final String NAME = "name";
        /** 栏目名对上常见叫法：「【临证要点】」归「鉴别要点」 */
        public static final String SECTION = "section";
    }

    /**
     * 内置分类的 code 别名。
     *
     * <p>关键词表的 key 是短名（care / syndrome），库里存的 code 是长名
     * （care / syndrome_manifestation）。两者对不上时按关键词归类的整段逻辑会静默空转 ——
     * 不报错，只是永远匹配不到。所以这里显式列一遍。
     */
    private static final Map<String, String> CODE_ALIAS = Map.of(
            "redflag", "red_flag",
            "syndrome", "syndrome_manifestation",
            "overview", "disease_overview");

    /**
     * 按标题给一组归类。四级依次尝试，先准后松：
     * 名字完全相同 → 同字异序 → 内置关键词 → 标题里含分类名。
     *
     * @return 一个都没对上时返回 null，调用方标「未匹配」交给人工
     */
    public static CategoryHit match(String title, List<KbCategory> cats) {
        if (title == null || title.isBlank() || cats == null || cats.isEmpty()) {
            return null;
        }
        String t = title.strip();
        String bare = cleanTitle(t);

        // 1) 分类名完全相同（去掉【】和编号后比）
        for (KbCategory c : cats) {
            if (c.getName() != null && bare.equals(c.getName().strip())) {
                return new CategoryHit(c, CategoryHit.EXACT);
            }
        }
        // 2) 同字异序：预防调护 / 调护预防 —— 教材各版本用词顺序不一致，这是最常见的「说法不一样」
        for (KbCategory c : cats) {
            String n = c.getName() == null ? "" : c.getName().strip();
            if (n.length() >= 3 && n.length() == bare.length() && sameChars(n, bare)) {
                return new CategoryHit(c, CategoryHit.SAME);
            }
        }
        // 3) 栏目名对分类名：内置 code 被换成了 cat_11 这类编号时，关键词表查不到，
        //    这一步按「人怎么叫这个栏目」去找同名分类
        CategoryHit bySection = matchBySectionName(bare, cats);
        if (bySection != null) {
            return bySection;
        }
        // 4) 内置关键词：按 code 别名归一后再查
        Map<String, KbCategory> byKey = new LinkedHashMap<>();
        for (KbCategory c : cats) {
            if (c.getCode() == null) {
                continue;
            }
            String key = c.getCode();
            for (Map.Entry<String, String> e : CODE_ALIAS.entrySet()) {
                if (e.getValue().equals(key)) {
                    key = e.getKey();
                    break;
                }
            }
            byKey.put(key, c);
        }
        for (Map.Entry<String, String[]> e : KEYWORDS.entrySet()) {
            KbCategory c = byKey.get(e.getKey());
            if (c == null) {
                continue;
            }
            for (String kw : e.getValue()) {
                if (bare.contains(kw)) {
                    return new CategoryHit(c, CategoryHit.KEYWORD);
                }
            }
        }
        // 5) 标题里含自建分类名
        for (KbCategory c : cats) {
            if (c.getCode() != null && KEYWORDS.containsKey(c.getCode())) {
                continue;
            }
            String n = c.getName() == null ? "" : c.getName().strip();
            if (n.length() >= 2 && bare.contains(n)) {
                return new CategoryHit(c, CategoryHit.NAME);
            }
        }
        return null;
    }

    /**
     * 栏目名对分类名：{@code 【临证要点】} → 「鉴别要点」，{@code （一）诊断} → 「诊断内容」。
     *
     * <p>为什么不能只靠「标题里含分类名」：反过来的情况更多 —— 分类叫「鉴别要点」，
     * 栏目叫「临证要点」，两个字面上谁也不含谁，但教材里这两块讲的都是怎么跟别的病分开。
     * 这张表就是把「教材的栏目叫法」翻成「客户库里的分类叫法」。
     */
    static CategoryHit matchBySectionName(String bare, List<KbCategory> cats) {
        if (bare == null || bare.isBlank() || cats == null || cats.isEmpty()) {
            return null;
        }
        for (Map.Entry<String, String[]> e : SECTION_NAMES.entrySet()) {
            if (!bare.contains(e.getKey())) {
                continue;
            }
            for (String want : e.getValue()) {
                for (KbCategory c : cats) {
                    String n = c.getName() == null ? "" : c.getName().strip();
                    if (n.length() >= 2 && n.contains(want)) {
                        return new CategoryHit(c, CategoryHit.SECTION);
                    }
                }
            }
        }
        return null;
    }

    /** 两串汉字是不是同一组字（顺序可不同） */
    private static boolean sameChars(String a, String b) {
        char[] x = a.toCharArray();
        char[] y = b.toCharArray();
        java.util.Arrays.sort(x);
        java.util.Arrays.sort(y);
        return java.util.Arrays.equals(x, y);
    }

    /** 按关键词表判类型；内置的先按 code 查，自建分类按名字字面匹配 */
    private static KbCategory matchCategory(String title, List<KbCategory> cats,
                                           Map<String, KbCategory> byCode) {
        for (Map.Entry<String, String[]> e : KEYWORDS.entrySet()) {
            KbCategory c = byCode.get(e.getKey());
            if (c == null) {
                continue;
            }
            for (String kw : e.getValue()) {
                if (title.contains(kw)) {
                    return c;
                }
            }
        }
        for (KbCategory c : cats) {
            if (c.getCode() != null && KEYWORDS.containsKey(c.getCode())) {
                continue;
            }
            if (c.getName() != null && !c.getName().isBlank() && title.contains(c.getName())) {
                return c;
            }
        }
        return null;
    }

    private static String joinPath(String chapter, String disease, String group, String title) {
        List<String> parts = new ArrayList<>();
        if (chapter != null && !chapter.isBlank()) {
            parts.add(chapter.strip());
        }
        if (disease != null && !disease.isBlank()) {
            parts.add(disease.strip());
        }
        if (group != null && !group.isBlank() && !group.equals(title)) {
            parts.add(group.strip());
        }
        if (title != null && !title.isBlank()) {
            parts.add(title.strip());
        }
        return parts.isEmpty() ? null : String.join("/", parts);
    }

    // ------------------------------------------------------------ 长度处理

    /**
     * 超长段按句子边界拆开，不硬切在字中间。
     *
     * <p>向量化续切也走这里 —— 同一个切点规则，不能出现「切片时表格保住了、
     * 入库时又从表格中间切一刀」。
     */
    public static List<String> splitByLength(String text, int max) {
        List<String> out = new ArrayList<>();
        String s = text.strip();
        while (s.length() > max) {
            int cut = findCut(s, max);
            out.add(s.substring(0, cut).strip());
            s = s.substring(cut).strip();
        }
        if (!s.isEmpty()) {
            // 尾巴太短（不到上限的 1/8）并进上一段：否则会产出一两句的碎片，
            // 碎片单独成向量时语义太弱，反而拉低召回
            if (!out.isEmpty() && s.length() < max / 8) {
                out.set(out.size() - 1, out.get(out.size() - 1) + "\n" + s);
            } else {
                out.add(s);
            }
        }
        return out;
    }

    /**
     * 找切点。优先在句末标点处断，其次在换行处断。
     *
     * <p><b>表格不许从中间切开</b>：markdown 表格每一行都以换行结尾，而换行正好是
     * 候选切点之一 —— 不设防的话表格一定被拦腰截断，切出来的半张表既读不懂也没有
     * 行列对应关系。落在表格内部的候选一律跳过，宁可超过上限也不破坏表格结构。
     */
    private static int findCut(String s, int max) {
        int floor = max / 2;
        List<int[]> tables = tableBlocks(s);
        for (int i = max; i > floor; i--) {
            char c = s.charAt(i - 1);
            if (c == '。' || c == '！' || c == '？' || c == '\n' || c == '；') {
                if (!insideTable(tables, i)) {
                    return i;
                }
            }
        }
        // 上限位置正卡在表格中间：整张表留给本片，从表尾之后重新开始
        int afterTable = tableEndAt(tables, max);
        return afterTable > 0 ? afterTable : max;
    }

    /**
     * 文中的 markdown 表格块，返回 [start, end) 字符区间。
     *
     * <p>判定标准只看行首是不是竖线 —— 教材里的表格经过 OCR/Word 转换后统一成
     * markdown，行首竖线是最稳的记号。带表头分隔行（{@code | --- |}）的也算，
     * 它本来就在同一个块里。
     */
    private static List<int[]> tableBlocks(String s) {
        List<int[]> out = new ArrayList<>();
        int pos = 0;
        int blockStart = -1;
        while (pos <= s.length()) {
            int nl = s.indexOf('\n', pos);
            int lineEnd = nl < 0 ? s.length() : nl;
            boolean isRow = s.substring(pos, lineEnd).stripLeading().startsWith("|");
            if (isRow) {
                if (blockStart < 0) {
                    blockStart = pos;
                }
            } else if (blockStart >= 0) {
                out.add(new int[]{blockStart, pos});
                blockStart = -1;
            }
            if (nl < 0) {
                break;
            }
            pos = nl + 1;
        }
        if (blockStart >= 0) {
            out.add(new int[]{blockStart, s.length()});
        }
        return out;
    }

    /** 位置 i 是否严格落在某张表格内部（贴表格前后边界不算） */
    private static boolean insideTable(List<int[]> tables, int i) {
        for (int[] r : tables) {
            if (i > r[0] && i < r[1]) {
                return true;
            }
        }
        return false;
    }

    /** 位置 i 落在表格内部时返回该表尾，否则 -1 */
    private static int tableEndAt(List<int[]> tables, int i) {
        for (int[] r : tables) {
            if (i > r[0] && i < r[1]) {
                return r[1];
            }
        }
        return -1;
    }

    /**
     * 短片合并：同疾病、同类型的相邻两片合成一片。
     * 类型不同绝不合并 —— 合并等于两类内容挤进一行，后面按类型过滤就废了。
     */
    private static List<Piece> mergeShort(List<Piece> pieces, int min, int max) {
        if (pieces.isEmpty()) {
            return pieces;
        }
        List<Piece> out = new ArrayList<>();
        Piece buf = pieces.get(0);
        for (int i = 1; i < pieces.size(); i++) {
            Piece cur = pieces.get(i);
            boolean sameCat = Objects.equals(buf.categoryId(), cur.categoryId())
                    && Objects.equals(buf.disease(), cur.disease());
            int merged = buf.charCount() + cur.charCount();
            if (sameCat && (buf.charCount() < min || cur.charCount() < min) && merged <= max) {
                String joined = joinText(buf.content(), cur.content());
                buf = new Piece(buf.disease(), buf.chapter(), buf.categoryId(), buf.categoryName(),
                        joined, buf.hint(), buf.sectionPath(), count(joined));
            } else {
                out.add(buf);
                buf = cur;
            }
        }
        out.add(buf);
        return out;
    }

    private static String joinText(String a, String b) {
        if (a.isEmpty()) {
            return b;
        }
        char last = a.charAt(a.length() - 1);
        if (last == '。' || last == '！' || last == '？' || last == '\n') {
            return a + "\n" + b;
        }
        return a + b;
    }

    // ------------------------------------------------------------ 小工具

    /** 有没有成句的标点 —— 有就是正文，不是标题 */
    private static boolean hasSentencePunct(String s) {
        return s.contains("。") || s.contains("，") || s.contains("；") || s.contains("：");
    }

    static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("\r\n", "\n").replace("\r", "\n")
                .replace('\u3000', ' ')
                .replaceAll("[ \t]+\n", "\n")
                .replaceAll("\n{3,}", "\n\n")
                .strip();
    }

    /** 字数按去空白算 —— 中文排版里空格和换行不该算进上下文预算 */
    public static int count(String s) {
        if (s == null) {
            return 0;
        }
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isWhitespace(s.charAt(i))) {
                n++;
            }
        }
        return n;
    }

}
