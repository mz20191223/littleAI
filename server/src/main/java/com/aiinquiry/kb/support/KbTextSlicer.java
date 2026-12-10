package com.aiinquiry.kb.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 把一份「子文档」切成知识片。
 *
 * <p><b>与拆分的关系</b>：拆分决定「把整本书分成 80 个文件」，本类决定
 * 「把其中一个文件分成 N 条可入库的知识」。前者产物是文件，后者产物是切片。
 *
 * <p><b>为什么五种切法是「降级链」而不是「并列竞争」</b>：
 * 拆分那五种（书签 / 字号 / 编号）各有胜负，判断不出谁更好，所以要逐个试跑打分。
 * 切片这五种是有优先级的 —— 文档自己的标题一定比编号准，编号一定比按段落准，
 * 按段落一定比按字数准。所以不必打分，沿链取第一个可用的就行。
 *
 * <pre>
 * 按标题 → 按编号 → 按段落 → 按固定字数
 * </pre>
 *
 * <p><b>一片是什么</b>：最细一级标题下的全部内容。教材里就是
 * 「1.风寒束表」下的临床表现 + 治法 + 代表方 + 方解 —— 这一簇正好能对上
 * 一个证型，再往下拆就只剩半句，往上合并就会把九个证型塞进一条。
 */
public final class KbTextSlicer {

    private KbTextSlicer() {
    }

    /** 自动：沿降级链取第一个可用的，本身不是一个真的切法 */
    public static final String AUTO = "auto";
    /** 按文档标题层级。docx 的标题样式 / 加粗小标题都算 */
    public static final String HEADING = "heading";
    /** 按正文编号。只认「1.」「（一）」「一、」这类，不认【】小标题 */
    public static final String NUMBERING = "numbering";
    /** 按自然段。一段一片，太短的相邻合并 */
    public static final String PARAGRAPH = "paragraph";
    /** 按固定字数。结构完全不可信时的兜底 */
    public static final String FIXED = "fixed";

    /** 一片 */
    public record Slice(int no, String title, String path, String content, int chars, String hint) {
    }

    /**
     * 一组：同一个标题下的若干片。
     *
     * <p>为什么要分组：一份子文档切出几十片，逐片改分类是干不完的活。
     * 同一个标题下的片几乎必然同类（「辨证论治」下面的都是证型表现），
     * 所以让人改「组」，系统再把结果落到组内每一片。
     */
    public record Group(String key, String title, String path, int sliceCount, int chars,
                        List<Slice> slices) {
    }

    /** 切完的结果 */
    public record Result(String method, List<Slice> slices, List<Group> groups,
                         List<String> warnings) {
    }

    /** 文档体检：决定哪种切法能用 */
    public record Signals(int titles, int subtitles, int numbered, int paragraphs,
                          int chars, int tables, int images) {

        /** 给页面看的一行字 */
        public String note() {
            StringBuilder sb = new StringBuilder();
            sb.append("正文 ").append(chars).append(" 字");
            if (titles > 0) {
                sb.append(" · 标题 ").append(titles).append(" 个");
            }
            if (subtitles > 0) {
                sb.append(" · 栏目/条目 ").append(subtitles).append(" 个");
            }
            if (numbered > 0) {
                sb.append(" · 编号 ").append(numbered).append(" 处");
            }
            sb.append(" · 自然段 ").append(paragraphs).append(" 个");
            if (tables > 0) {
                sb.append(" · 表格 ").append(tables).append(" 张");
            }
            if (images > 0) {
                sb.append(" · 图 ").append(images).append(" 张");
            }
            return sb.toString();
        }
    }

    // ------------------------------------------------------------ 体检

    public static Signals signalsOf(List<KbOutline.Block> blocks) {
        int title = 0, sub = 0, num = 0, para = 0, chars = 0, img = 0;
        for (KbOutline.Block b : blocks) {
            chars += b.chars();
            switch (b.kind()) {
                case KbOutline.KIND_TITLE -> title++;
                case KbOutline.KIND_SUBTITLE -> {
                    sub++;
                    if (NUMBERED_ONLY.matcher(b.text()).find()) {
                        num++;
                    }
                }
                case KbOutline.KIND_IMAGE -> img++;
                default -> {
                    if (b.chars() > 0) {
                        para++;
                        if (NUMBERED_ONLY.matcher(b.text()).find()) {
                            num++;
                        }
                    }
                }
            }
        }
        return new Signals(title, sub, num, para, chars, 0, img);
    }

    /** 只认编号的一层：`1.` `（一）` `一、` `第一节`，不认【】 */
    private static final Pattern NUMBERED_ONLY = Pattern.compile(
                    "^(?:第[一二三四五六七八九十百零]+[章节]"
                            + "|[一二三四五六七八九十百]+[、.．]"
                            + "|\\d{1,2}(?:\\.\\d{1,2})*[、.．]"
                            + "|[\\(（]\\d{1,2}[\\)）]"
                            + "|[①②③④⑤⑥⑦⑧⑨⑩])");

    /** 括号层小标题：「（一）外感头痛」——它比【辨证论治】细、比「1.风寒头痛」粗 */
    private static final Pattern PAREN_HEAD =
            Pattern.compile("^[（(][一二三四五六七八九十\\d]{1,3}[）)]");

    // ------------------------------------------------------------ 推荐

    /**
     * 沿降级链取第一个可用的。返回的是具体切法，不会是 {@link #AUTO}。
     *
     * <p>可用性门槛故意定得低：按标题切只要有 3 个标题就认为能用 ——
     * 少于 3 个切出来和整篇没区别，不如往下走按段落。
     */
    public static String recommend(Signals s) {
        if (s.titles() + s.subtitles() >= 3) {
            return HEADING;
        }
        if (s.numbered() >= 3) {
            return NUMBERING;
        }
        if (s.paragraphs() >= 3) {
            return PARAGRAPH;
        }
        return FIXED;
    }

    /** 某种切法可不可用；不可用时返回原因（给下拉项置灰用） */
    public static String whyUnavailable(Signals s, String method) {
        return switch (method) {
            case HEADING -> s.titles() + s.subtitles() >= 3
                    ? null : "这份文档检测不到标题（标题样式、加粗小标题都没有）";
            case NUMBERING -> s.numbered() >= 3
                    ? null : "检测不到「1.」「（一）」这类编号";
            case PARAGRAPH -> s.paragraphs() >= 3
                    ? null : "检测不到自然段，整篇是一块";
            case FIXED -> null;
            default -> null;
        };
    }

    /** 诊断结论一句话：说清「检测到什么、所以推荐哪个」 */
    public static String diagnosisOf(Signals s, String picked, int sliceCount) {
        StringBuilder sb = new StringBuilder();
        if (picked.equals(HEADING)) {
            sb.append("检测到 ").append(s.titles() + s.subtitles()).append(" 个标题");
        } else if (picked.equals(NUMBERING)) {
            sb.append("没有可用标题，检测到 ").append(s.numbered()).append(" 处编号");
        } else if (picked.equals(PARAGRAPH)) {
            sb.append("没有标题也没有编号，检测到 ").append(s.paragraphs()).append(" 个自然段");
        } else {
            sb.append("整篇结构不可信");
        }
        sb.append(" → 推荐：").append(nameOf(picked));
        if (sliceCount > 0) {
            sb.append("，预计切成 ").append(sliceCount).append(" 片");
        }
        return sb.toString();
    }

    public static String nameOf(String method) {
        return switch (method) {
            case HEADING -> "按标题切";
            case NUMBERING -> "按编号切";
            case PARAGRAPH -> "按段落切";
            case FIXED -> "按固定字数切";
            default -> "自动判断";
        };
    }

    public static String basisOf(String method) {
        return switch (method) {
            case HEADING -> "用文档自己的标题当边界，保留「章 / 病 / 栏目」层级";
            case NUMBERING -> "用「一、」「1.1」「（一）」这类序号当边界";
            case PARAGRAPH -> "按自然段切，段太长再按句号断开";
            case FIXED -> "不听结构，每 N 字一片，可往回带一点重叠";
            default -> "根据检测结果自动选";
        };
    }

    // ------------------------------------------------------------ 切

    /**
     * @param method   HEADING / NUMBERING / PARAGRAPH / FIXED；AUTO 会先归一成具体切法
     * @param maxChars 单片上限；超过就按句号再拆
     * @param minChars 单片下限；低于它的相邻同路径片合并
     */
    public static Result slice(List<KbOutline.Block> blocks, String method,
                               int maxChars, int minChars) {
        Signals s = signalsOf(blocks);
        String use = method == null || AUTO.equals(method) ? recommend(s) : method;
        int max = Math.max(200, maxChars);
        int min = Math.max(20, Math.min(minChars, max / 2));

        List<Slice> raw = switch (use) {
            case HEADING -> byHeading(blocks, max);
            case NUMBERING -> byNumbering(blocks, max);
            case PARAGRAPH -> byParagraph(blocks, max);
            default -> byFixed(blocks, max);
        };
        List<Slice> merged = mergeShort(raw, min, max);
        List<Slice> kept = dropTitleOnly(merged);
        List<String> warnings = new ArrayList<>();
        if (kept.isEmpty()) {
            warnings.add("按这种方式一片都没切出来，换成按固定字数再试");
        }
        if (FIXED.equals(use)) {
            warnings.add("按字数切会从句子中间断开，检索时可能出现半句话；"
                    + "只在这一份文档的结构完全认不出时才建议用它");
        }
        // 重新编号：合并和再拆之后序号必须连续
        List<Slice> renumbered = new ArrayList<>();
        for (int i = 0; i < kept.size(); i++) {
            Slice x = kept.get(i);
            renumbered.add(new Slice(i + 1, x.title(), x.path(), x.content(), x.chars(), x.hint()));
        }
        return new Result(use, renumbered, group(renumbered), warnings);
    }

    /**
     * 丢掉「只有标题、没有正文」的片。
     *
     * <p>教材里每个栏目开头都是一行标题，紧接着就是下一级标题 ——
     * 于是 {@code 【辨证论治】} 单独出了 6 个字的片，{@code （一）外感头痛} 出了 7 个字。
     * 这种片进了向量库只会稀释检索，而且它的层级信息早就存在于子片的路径里，
     * 丢掉一点内容都不损失。
     */
    private static List<Slice> dropTitleOnly(List<Slice> in) {
        List<Slice> out = new ArrayList<>();
        for (Slice s : in) {
            String t = s.title() == null ? "" : s.title().strip();
            if (!t.isEmpty() && s.chars() <= KbSplitter.count(t) + 6) {
                continue;
            }
            out.add(s);
        }
        return out;
    }

    // ------------------------------------------------------------ 四种切法

    /**
     * 按标题：每个标题开一组，组的内容是标题 + 到下一个标题前的所有块。
     *
     * <p>标题分两类都算：章节标题（KIND_TITLE，带层级）和节内小标题
     * （KIND_SUBTITLE，即【病因病机】、1.风寒束表）。后者才是切片的真正落点 ——
     * 教材里「辨证论治」下面九个证型，要切到证型而不是切到栏目。
     */
    private static List<Slice> byHeading(List<KbOutline.Block> blocks, int max) {
        List<Slice> out = new ArrayList<>();
        String chapter = null;   // 最外层标题，如「第一节 头痛」
        String section = null;   // 最近的【】栏目，如「辨证论治」
        String group = null;     // 括号层，如「（一）外感头痛」
        String title = null;     // 最细一级，如「1.风寒头痛」—— 切片真正落在这里
        StringBuilder buf = new StringBuilder();
        String hint = null;

        for (KbOutline.Block b : blocks) {
            boolean head = b.isTitle() || b.isSubtitle();
            if (head) {
                flush(out, title, pathOf(chapter, section, group, title), buf, max, hint);
                String t = b.text();
                if (b.isTitle()) {
                    chapter = t;
                    section = null;
                    group = null;
                    title = t;
                } else if (isBracket(t)) {
                    section = t;
                    group = null;
                    title = t;
                } else if (PAREN_HEAD.matcher(t).find()) {
                    group = t;
                    title = t;
                } else {
                    title = t;
                }
                hint = "标题「" + t + "」";
                buf.setLength(0);
                buf.append(t);
                continue;
            }
            if (b.kind() == KbOutline.KIND_IMAGE) {
                // 图片本身没有文字，留个记号，避免切片里出现「这里有张图」却什么都没有
                if (buf.length() > 0) {
                    buf.append('\n').append("[图]");
                }
                continue;
            }
            if (b.chars() == 0) {
                continue;
            }
            if (buf.length() > 0) {
                buf.append('\n');
            }
            buf.append(b.text());
        }
        flush(out, title, pathOf(chapter, section, group, title), buf, max, hint);
        return out;
    }

    /**
     * 按编号：只认以编号开头的行。跟按标题的区别是不把【】当切点 ——
     * 有些文档【】是排版装饰，真正的层级只在编号上。
     */
    private static List<Slice> byNumbering(List<KbOutline.Block> blocks, int max) {
        List<Slice> out = new ArrayList<>();
        String chapter = null;
        String section = null;
        String title = null;
        StringBuilder buf = new StringBuilder();
        String hint = null;

        for (KbOutline.Block b : blocks) {
            boolean head = b.isTitle()
                    || (b.isSubtitle() && NUMBERED_ONLY.matcher(b.text()).find());
            if (head) {
                flush(out, title, pathOf(chapter, section, null, title), buf, max, hint);
                String t = b.text();
                if (b.isTitle()) {
                    chapter = t;
                    section = null;
                }
                title = t;
                hint = "编号「" + t + "」";
                buf.setLength(0);
                buf.append(t);
                continue;
            }
            if (b.kind() == KbOutline.KIND_IMAGE || b.chars() == 0) {
                continue;
            }
            // 没被认成标题的【】行，当上一层的栏目计入路径，但不切开
            if (b.isSubtitle() && isBracket(b.text())) {
                if (buf.length() > 0) {
                    buf.append('\n');
                }
                buf.append(b.text());
                section = b.text();
                continue;
            }
            if (buf.length() > 0) {
                buf.append('\n');
            }
            buf.append(b.text());
        }
        flush(out, title, pathOf(chapter, section, null, title), buf, max, hint);
        return out;
    }

    /** 按段落：一块一片，路径取最近的标题，纯粹为「结构不可信」兜底 */
    private static List<Slice> byParagraph(List<KbOutline.Block> blocks, int max) {
        List<Slice> out = new ArrayList<>();
        String chapter = null;
        String section = null;
        for (KbOutline.Block b : blocks) {
            if (b.isTitle()) {
                chapter = b.text();
                section = null;
                continue;
            }
            if (b.isSubtitle()) {
                section = b.text();
                continue;
            }
            if (b.kind() == KbOutline.KIND_IMAGE || b.chars() == 0) {
                continue;
            }
            for (String piece : splitByLength(b.text(), max)) {
                out.add(new Slice(0, null, pathOf(chapter, section, null, null),
                        piece, KbSplitter.count(piece), "自然段"));
            }
        }
        return out;
    }

    /** 按固定字数：把全文拼起来硬切，只在句末断 */
    private static List<Slice> byFixed(List<KbOutline.Block> blocks, int max) {
        StringBuilder all = new StringBuilder();
        for (KbOutline.Block b : blocks) {
            if (b.kind() == KbOutline.KIND_IMAGE || b.chars() == 0) {
                continue;
            }
            if (all.length() > 0) {
                all.append('\n');
            }
            all.append(b.text());
        }
        List<Slice> out = new ArrayList<>();
        for (String piece : splitByLength(all.toString(), max)) {
            out.add(new Slice(0, null, null, piece, KbSplitter.count(piece), "按字数"));
        }
        return out;
    }

    // ------------------------------------------------------------ 聚合与合并

    /** 按路径聚合：一片都没有的组不出现，保证「组 = 页面上的一行」 */
    private static List<Group> group(List<Slice> slices) {
        Map<String, List<Slice>> map = new LinkedHashMap<>();
        for (Slice s : slices) {
            String key = s.path() == null || s.path().isBlank() ? "（未归属）" : s.path();
            map.computeIfAbsent(key, k -> new ArrayList<>()).add(s);
        }
        List<Group> out = new ArrayList<>();
        for (Map.Entry<String, List<Slice>> e : map.entrySet()) {
            List<Slice> list = e.getValue();
            int chars = 0;
            for (Slice s : list) {
                chars += s.chars();
            }
            String key = e.getKey();
            String title = key.contains("/") ? key.substring(key.lastIndexOf('/') + 1) : key;
            out.add(new Group(key, title, key, list.size(), chars, list));
        }
        return out;
    }

    /** 太短的和后面同路径的合并 —— 单独一条「（一）诊断」只有四个字，进了向量库也是噪声 */
    private static List<Slice> mergeShort(List<Slice> in, int min, int max) {
        List<Slice> out = new ArrayList<>();
        for (Slice s : in) {
            if (!out.isEmpty()) {
                Slice last = out.get(out.size() - 1);
                boolean samePath = java.util.Objects.equals(last.path(), s.path());
                int merged = last.chars() + s.chars();
                if (samePath && (last.chars() < min || s.chars() < min) && merged <= max) {
                    String joined = join(last.content(), s.content());
                    out.set(out.size() - 1, new Slice(last.no(), last.title(), last.path(),
                            joined, KbSplitter.count(joined), last.hint()));
                    continue;
                }
            }
            out.add(s);
        }
        return out;
    }

    private static void flush(List<Slice> out, String title, String path,
                              StringBuilder buf, int max, String hint) {
        String text = buf.toString().strip();
        if (text.isEmpty()) {
            return;
        }
        if (KbSplitter.count(text) <= max) {
            out.add(new Slice(0, title, path, text, KbSplitter.count(text), hint));
            return;
        }
        for (String piece : splitByLength(text, max)) {
            out.add(new Slice(0, title, path, piece, KbSplitter.count(piece), hint));
        }
    }

    /** 超长按句末标点断开，不切在字中间 */
    private static List<String> splitByLength(String text, int max) {
        List<String> out = new ArrayList<>();
        String s = text == null ? "" : text.strip();
        while (s.length() > max) {
            int cut = max;
            for (int i = max; i > max / 2; i--) {
                char c = s.charAt(i - 1);
                if (c == '。' || c == '！' || c == '？' || c == '；' || c == '\n') {
                    cut = i;
                    break;
                }
            }
            out.add(s.substring(0, cut).strip());
            s = s.substring(cut).strip();
        }
        if (!s.isEmpty()) {
            out.add(s);
        }
        return out;
    }

    private static String join(String a, String b) {
        if (a.isEmpty()) {
            return b;
        }
        char last = a.charAt(a.length() - 1);
        return (last == '。' || last == '！' || last == '？') ? a + "\n" + b : a + b;
    }

    private static String pathOf(String chapter, String section, String group, String title) {
        List<String> parts = new ArrayList<>();
        addIfNew(parts, chapter);
        addIfNew(parts, section);
        addIfNew(parts, group);
        addIfNew(parts, title);
        return String.join("/", parts);
    }

    /** 加进路径，但和已有任何一层重复就不加 —— 避免「第一节 头痛/第一节 头痛」 */
    private static void addIfNew(List<String> parts, String v) {
        if (v == null || v.isBlank()) {
            return;
        }
        String s = v.strip();
        if (!parts.contains(s)) {
            parts.add(s);
        }
    }

    /** 整行被【】包住 */
    private static boolean isBracket(String t) {
        return t != null && t.startsWith("【") && t.endsWith("】") && t.length() <= 20;
    }
}
