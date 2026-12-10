package com.aiinquiry.kb.support;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 从 PDF 里取标题层级与段落：<b>章节靠书签，段落靠版面几何</b>。
 *
 * <p>PDF 没有 Word 那种大纲级别，但正式出版物几乎都带书签（阅读器左侧的目录）。
 * 书签是编辑做进去的，写着「这一条是第几级、在第几页」，比任何排版推断都可信。
 * 书签只给页码不给行号，所以还要逐页抽成行，再用书签标题去行里找落点 ——
 * 书签顺序与正文顺序一致，用单调游标往前推就行，同名标题（两处「总论」）也不会串。
 * 实测一份 600 页 / 126 条书签的教材，125 条能精确命中原行，剩下 1 条是纯图片的封面。
 *
 * <p><b>段落为什么不能只靠标点切</b>：排印出来的正文是被版面硬断行的（三十来个字一行），
 * 最初按「行尾是不是句末标点」往回拼。这条规则对正文有效，但对<b>标题行</b>无效 ——
 * 【病因病机】没有句号，就被当成「一句没说完的话」并进了下一段的开头，
 * 生成出来的 Word 里一个标题都没有，切片器找不到病机段、治法段的锚点。
 *
 * <p><b>改用版面几何</b>（字号、缩进、左边距，各家 PDF 解析工具的通行做法）：
 * 中文书籍每一段的<b>首行缩进两个字</b>，续行则顶到左边距。这本书实测
 * 续行左边界恒为 72pt、段落首行恒为 102pt（正好差两个 15pt 全角字），
 * 一万七千多行全部落在这两档，只有图题（11pt 居中）、目录页、封面页例外。
 * 于是判据变成：<b>这一行比左边距更靠右半个字以上，就是新段落的头一行</b>。
 * 标题行天然满足（它也缩进），于是【病因病机】自己就成了一段，不需要额外规则。
 *
 * <p>在此之上补三条正则，把「哪些段是标题」认出来：整行被【】包住、
 * 整行是（一）～（十）这类小标题、整行以「图4-1 / 表4-1」开头。
 * 它们写成 {@link KbOutline#KIND_SUBTITLE} / {@link KbOutline#KIND_CAPTION}，
 * <b>不参与章节层级统计</b>，否则推荐层级会被这些小标题拉到第 4、5 层。
 */
public final class KbPdfOutline {

    private KbPdfOutline() {
    }

    /** 一行正文。x 是左边界，size 是这一行最大的字号 —— 这两个数就是分段的全部依据 */
    public record Line(int page, String text, float x, float size) {
    }

    /** 一张图。ordinal 是它在所在页里的序号，生成时按这个位置重新取出图片 */
    public record Pic(int page, int ordinal, int width, int height) {
    }

    /** 一条书签：标题原文、层级、落点页码 */
    public record Toc(String title, int level, int page, int order) {
    }

    /**
     * 只读一次的结果：行、图、书签。
     *
     * <p>拆成「读」和「组装」两半，是因为一本书可能要用好几种切法试着拆：
     * 书签、字号、编号各组装一遍，互相比较打分。读 PDF 是几秒的事，
     * 每种切法都重读一遍就太亏了。
     */
    public record Doc(List<Line> lines, List<Pic> pics, List<Toc> tocs, int pageCount) {
    }

    /**
     * 解析结果。blocks 按阅读顺序排好，区间切分直接用它；
     * pics 的顺序与 blocks 里 IMAGE 块的出现顺序一一对应。
     */
    public record Parsed(List<KbOutline.Block> blocks, List<Line> lines, List<Pic> pics,
                         int pageCount, int chars, int imageCount) {
    }

    /** 边界来源：书签目录 */
    public static final String BY_BOOKMARK = "bookmark";
    /** 边界来源：字号层级（标题字号明显大于正文） */
    public static final String BY_FONT = "font";
    /** 边界来源：正文里的编号（第X章 / 第X节 / 一、 / （一）） */
    public static final String BY_NUMBERING = "numbering";
    /** 不认标题，整本一份 */
    public static final String BY_NONE = "none";

    /** 小于这个尺寸的图当装饰（logo、线条），不进正文 */
    private static final int MIN_IMG_W = 150;
    private static final int MIN_IMG_H = 50;

    /** 书签标题在行里往后找多少行还没找到就放弃 */
    private static final int MATCH_WINDOW = 80;

    /** 整行就是一个【…】小标题，例：【病因病机】 */
    private static final Pattern SECTION_HEAD = Pattern.compile("^【[^【】]{1,14}】$");

    /** 整行就是一个（一）～（十）小标题，例：（一）诊断 */
    private static final Pattern SUB_HEAD =
            Pattern.compile("^[（(][一二三四五六七八九十]{1,3}[）)][^。；]{0,14}$");

    /**
     * 整行就是「编号 + 短名」，例：1.风寒束表 / 3.辨兼夹证 / 2.时行疫毒。
     *
     * <p>这类行在书里是<b>证型名、病机条目</b>，正是切片最需要的锚点，
     * 所以宁可单拎出来当小标题，也不让它混在正文段里。判据卡在「不超过 14 字、
     * 中间没有逗号句号」，长的编号句子（1.以卫表及鼻咽症状为主，可见…）落不进来。
     */
    private static final Pattern NUM_HEAD =
            Pattern.compile("^\\d{1,2}[.．、]\\s*[^，。；：、,]{2,14}$");

    /** 图题、表题，例：图4-1 感冒的病因病机演变图 / 表 4-1 实证与虚证辨别表 */
    private static final Pattern CAPTION = Pattern.compile("^[图表]\\s*\\d+\\s*[-–—.．]\\s*\\d+");

    /*
     * 编号族：没书签时的第二选择。按「篇 > 章 > 节 > 一、 > （一）」五档认层级，
     * 排在前面的档位没出现就整档跳过（有的书不分篇，直接第一章）。
     * 每条都要求整行匹配且不长 —— 正文里出现「第X节」都在句中，不会占满整行。
     */
    private static final Pattern N_PIAN = Pattern.compile("^[上中下]篇[\\s　]*\\S{0,20}$");
    private static final Pattern N_ZHANG =
            Pattern.compile("^第[一二三四五六七八九十百零〇]{1,4}章[\\s　]*\\S{0,25}$");
    private static final Pattern N_JIE =
            Pattern.compile("^第[一二三四五六七八九十百零〇]{1,4}节[\\s　]*\\S{0,25}$");
    private static final Pattern N_DUN = Pattern.compile("^[一二三四五六七八九十]{1,3}、[^。；，,]{0,20}$");
    private static final Pattern N_KUO =
            Pattern.compile("^[（(][一二三四五六七八九十]{1,3}[）)][^。；，,]{0,20}$");

    /** 字号至少比正文大这么多才算标题候选。1.15 是留出排版抖动余量的下限 */
    private static final float TITLE_SIZE = 1.15f;

    /** 字号层级最多认到第几层。再往下就是图注、脚注这类，切出来没意义 */
    private static final int FONT_MAX_LEVEL = 4;

    /** 字号比正文大这么多、又没长到一句话，就当小标题 */
    private static final float BIG_SIZE = 1.5f;

    // ------------------------------------------------------------ 对外

    public static KbOutline.Outline analyze(Parsed parsed, Integer level) {
        KbOutline.Outline o = KbOutline.build(parsed.blocks(), level, null);
        List<String> w = new ArrayList<>(o.warnings());
        if (parsed.imageCount() > 0) {
            w.add("有 " + parsed.imageCount() + " 张图片（多是证型表格截图），"
                    + "确认拆分时会逐张识别成文字表格；这一步要花时间，请耐心等");
        }
        return new KbOutline.Outline(o.maxLevel(), o.levels(), o.pickedLevel(), o.sections(), w);
    }

    // ------------------------------------------------------------ 解析

    /** 解析一次，按书签切。别的切法用 {@link #read} + {@link #assemble}，读的那一步只做一次 */
    public static Parsed parse(Path pdf) throws IOException {
        Doc doc = read(pdf);
        Assembled as = assembleWithPics(doc, BY_BOOKMARK);
        int chars = 0;
        for (KbOutline.Block b : as.blocks()) {
            chars += b.chars();
        }
        return new Parsed(as.blocks(), doc.lines(), as.pics(), doc.pageCount(), chars, as.pics().size());
    }

    /** 只读一次：行（带坐标与字号）、图、书签。一本 600 页的书这一步要几秒 */
    public static Doc read(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            int pages = doc.getNumberOfPages();

            // 1) 书签 → 层级 + 页码
            List<Toc> tocs = new ArrayList<>();
            PDDocumentOutline root = doc.getDocumentCatalog().getDocumentOutline();
            if (root != null) {
                walk(root, 0, doc, tocs);
            }

            // 2) 逐页抽行，同时把每行的左边界与字号带出来（分段的依据）
            Rows stripper = new Rows();
            for (int p = 1; p <= pages; p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                try {
                    stripper.getText(doc);
                } catch (Exception ignored) {
                    // 单页抽不出来不影响其它页
                }
            }
            List<Line> lines = new ArrayList<>();
            for (Line l : stripper.rows) {
                if (!isPageNumber(l.text())) {
                    lines.add(l);
                }
            }

            // 3) 每页的图片
            List<Pic> pics = new ArrayList<>();
            for (int p = 1; p <= pages; p++) {
                PDPage page = doc.getPage(p - 1);
                int ordinal = 0;
                for (PicRef ref : imagesOf(page)) {
                    if (ref.width() >= MIN_IMG_W && ref.height() >= MIN_IMG_H) {
                        pics.add(new Pic(p, ordinal, ref.width(), ref.height()));
                    }
                    ordinal++;
                }
            }

            return new Doc(lines, pics, tocs, pages);
        }
    }

    /**
     * 按某种边界来源把行组装成块。
     *
     * <p>边界来源只影响「哪些行是标题、是第几级」，其余（段落怎么并、
     * 图题怎么跟着图、图落在页尾还是跟着图题）三家共用同一套 ——
     * 否则同一条内容换个切法就变样，没法比对。
     */
    public static List<KbOutline.Block> assemble(Doc doc, String source) {
        return assembleWithPics(doc, source).blocks();
    }

    /** 组装结果：块 + 图片（顺序与块里 IMAGE 出现的顺序严格一致，取像素就按这个顺序取） */
    public record Assembled(List<KbOutline.Block> blocks, List<Pic> pics) {
    }

    /**
     * 图题往后最多隔几页还能等到自己的图。
     *
     * <p>教材里表格跨页是常态：图题印在上一页末尾、表体图在下一页开头。
     * 原来要求「本页图题数 == 本页图片数」才配对，一跨页等式就崩，
     * 图只能被丢到页尾，于是跨过标题边界、落进下一个栏目
     * （实测感冒那节三张表各错后一组：表4-1 的表体跑进「2.辨风寒与风热」）。
     */
    private static final int PAIR_GAP = 1;

    public static Assembled assembleWithPics(Doc doc, String source) {
        List<Line> lines = doc.lines();
        List<Pic> pics = doc.pics();
        int pages = doc.pageCount();

        // 1) 先量版面：左边距、正文字号。字号切法要用它，所以得排在前头
        float bodySize = bodySizeOf(lines);
        int leftEdge = leftEdgeOf(lines, bodySize);

        // 2) 标题落点：三种来源各算一套
        Map<Integer, Toc> titleAt = switch (source == null ? BY_BOOKMARK : source) {
            case BY_FONT -> fontTitles(lines, bodySize);
            case BY_NUMBERING -> numberingTitles(lines, bodySize);
            case BY_NONE -> Map.of();
            default -> bind(doc.tocs(), lines);
        };

        // 3) 先只排文字，图留到第 5 步：图归哪个图题要跨页判断，排文字时就定不下来
        List<KbOutline.Block> text = new ArrayList<>();
        List<Integer> textPage = new ArrayList<>();   // 每个文本块属于第几页
        List<Integer> capPos = new ArrayList<>();     // 每个图题在 text 里的下标
        List<Integer> capPage = new ArrayList<>();
        Map<Integer, Integer> pageTail = new HashMap<>();  // 页号 → 该页结束时的 text 长度

        StringBuilder para = new StringBuilder();
        int li = 0;
        for (int p = 1; p <= pages; p++) {
            int from = li;
            while (li < lines.size() && lines.get(li).page() == p) {
                li++;
            }
            int to = li;

            for (int i = from; i < to; i++) {
                Line line = lines.get(i);
                String t = line.text();

                Toc toc = titleAt.get(i);
                if (toc != null) {
                    flush(text, para);
                    padPage(textPage, text, p);
                    text.add(KbOutline.Block.title(text.size(), toc.level(), toc.title()));
                    textPage.add(p);
                    continue;
                }
                if (CAPTION.matcher(t).find()) {
                    flush(text, para);
                    padPage(textPage, text, p);
                    capPos.add(text.size());
                    capPage.add(p);
                    text.add(KbOutline.Block.caption(text.size(), t));
                    textPage.add(p);
                    continue;
                }
                if (isSubtitle(t, line.size(), bodySize)) {
                    flush(text, para);
                    padPage(textPage, text, p);
                    text.add(KbOutline.Block.subtitle(text.size(), t));
                    textPage.add(p);
                    continue;
                }
                // 比左边距更靠右半个字以上 = 这是新段落的头一行
                if (isNewParagraph(line, leftEdge, bodySize)) {
                    flush(text, para);
                    padPage(textPage, text, p);
                }
                para.append(t);
            }
            // 页尾：落完当前段再记尾位置（不按页强行断段，段落能跨页接着走）
            flush(text, para);
            padPage(textPage, text, p);
            pageTail.put(p, text.size());
        }
        flush(text, para);
        padPage(textPage, text, pages);

        return place(pics, text, textPage, capPos, capPage, pageTail);
    }

    /** 把落下的块记上页号，保持 textPage 与 text 等长 */
    private static void padPage(List<Integer> page, List<KbOutline.Block> text, int p) {
        while (page.size() < text.size()) {
            page.add(p);
        }
    }

    /**
     * 第 4、5 步：给图找图题，再把图插回去。
     *
     * <p>配图规则是<b>队列</b>而不是「本页数量相等」：图题按出现顺序排队，
     * 图按出现顺序领队头，允许图比图题晚 PAIR_GAP 页。跨页表格因此能配上，
     * 而「同页 2 个图题 + 1 张图」这种也不会整页崩掉。
     *
     * <p>返回的 pics 顺序与块里 IMAGE 出现顺序同步维护 —— 生成阶段要靠
     * 「第几个 IMAGE 块」去取「第几张图」，顺序一乱表就贴错栏。
     */
    private static Assembled place(List<Pic> pics, List<KbOutline.Block> text,
                                   List<Integer> textPage, List<Integer> capPos,
                                   List<Integer> capPage, Map<Integer, Integer> pageTail) {
        int n = pics.size();
        int[] capPic = new int[capPos.size()];
        Arrays.fill(capPic, -1);

        int ci = 0;
        for (int k = 0; k < n; k++) {
            Pic pic = pics.get(k);
            while (ci < capPos.size()) {
                if (capPic[ci] >= 0) {
                    ci++;
                    continue;
                }
                int gap = pic.page() - capPage.get(ci);
                if (gap < 0) {
                    break;              // 图印在图题之前（图题在表下方那种），不硬配
                }
                if (gap <= PAIR_GAP) {
                    capPic[ci] = k;
                    ci++;
                    break;
                }
                ci++;                   // 图题等了 PAIR_GAP 页还没图：它本来就没配图
            }
        }

        Map<Integer, Integer> picAtCap = new HashMap<>();
        boolean[] used = new boolean[n];
        for (int i = 0; i < capPos.size(); i++) {
            if (capPic[i] >= 0) {
                picAtCap.put(capPos.get(i), capPic[i]);
                used[capPic[i]] = true;
            }
        }
        Map<Integer, List<Integer>> orphanByPage = new HashMap<>();
        for (int k = 0; k < n; k++) {
            if (!used[k]) {
                orphanByPage.computeIfAbsent(pics.get(k).page(), x -> new ArrayList<>()).add(k);
            }
        }

        List<KbOutline.Block> blocks = new ArrayList<>();
        List<Pic> ordered = new ArrayList<>();
        for (int i = 0; i < text.size(); i++) {
            KbOutline.Block b = text.get(i);
            blocks.add(new KbOutline.Block(blocks.size(), b.kind(), b.level(), b.text(), b.chars()));

            Integer pi = picAtCap.get(i);
            if (pi != null) {
                addPic(blocks, ordered, pics.get(pi));
                used[pi] = true;
            }

            // 页尾：没配上图题的图，落完本页最后一个块再补
            int p = textPage.get(i);
            if (i == pageTail.getOrDefault(p, 0) - 1) {
                for (int k : orphanByPage.getOrDefault(p, List.of())) {
                    if (used[k]) {
                        continue;
                    }
                    used[k] = true;
                    addPic(blocks, ordered, pics.get(k));
                }
            }
        }
        // 整页只有图、一个文字块都没有时上面挂不上去，按原顺序补在末尾
        for (int k = 0; k < n; k++) {
            if (!used[k]) {
                addPic(blocks, ordered, pics.get(k));
            }
        }
        return new Assembled(blocks, ordered);
    }

    private static void addPic(List<KbOutline.Block> blocks, List<Pic> ordered, Pic pic) {
        ordered.add(pic);
        blocks.add(KbOutline.Block.image(blocks.size(), "图片：原书第 " + pic.page() + " 页"));
    }

    /** 第 page 页第 ordinal 张图，给生成阶段取原始像素用 */
    public static PDImageXObject imageAt(PDDocument doc, int page, int ordinal) {
        PDResources res = doc.getPage(page - 1).getResources();
        int i = 0;
        for (var name : res.getXObjectNames()) {
            try {
                PDXObject x = res.getXObject(name);
                if (!(x instanceof PDImageXObject img)) {
                    continue;
                }
                if (i == ordinal) {
                    return img;
                }
                i++;
            } catch (IOException ignored) {
                // 一张取不到不影响其它
            }
        }
        return null;
    }

    // ------------------------------------------------------------ 逐行带位置

    /**
     * 把每一行连同它的左边界、字号一起留下来。
     *
     * <p>PDF 里存的只是「在 (72, 480) 用 15pt 宋体画这几个字」，
     * 行和段都是不存在的概念，得自己从坐标里推。
     */
    private static final class Rows extends PDFTextStripper {

        private final List<Line> rows = new ArrayList<>();

        private Rows() throws IOException {
            super();
            setSortByPosition(true);
        }

        @Override
        protected void writeString(String text, List<TextPosition> positions) {
            if (text == null || positions == null || positions.isEmpty()) {
                return;
            }
            String t = text.strip();
            if (t.isEmpty()) {
                return;
            }
            float x = Float.MAX_VALUE;
            float size = 0;
            for (TextPosition tp : positions) {
                x = Math.min(x, tp.getXDirAdj());
                size = Math.max(size, tp.getFontSizeInPt());
            }
            rows.add(new Line(getCurrentPageNo(), t, x, size));
        }
    }

    /** 正文字号：按「字符数」加权取众数，免得目录页、封面页的字号把结论带偏 */
    public static float bodySizeOf(List<Line> lines) {
        Map<Float, Integer> chars = new HashMap<>();
        for (Line l : lines) {
            chars.merge(round1(l.size()), l.text().length(), Integer::sum);
        }
        float best = 0;
        int most = 0;
        for (Map.Entry<Float, Integer> e : chars.entrySet()) {
            if (e.getValue() > most) {
                most = e.getValue();
                best = e.getKey();
            }
        }
        return best <= 0 ? 12f : best;
    }

    /** 左边距：正文字号的行里出现最多的那个左边界，就是续行顶格的位置 */
    private static int leftEdgeOf(List<Line> lines, float bodySize) {
        Map<Integer, Integer> cnt = new HashMap<>();
        for (Line l : lines) {
            if (Math.abs(l.size() - bodySize) < 0.6f) {
                cnt.merge(Math.round(l.x()), 1, Integer::sum);
            }
        }
        int best = 0;
        int most = 0;
        for (Map.Entry<Integer, Integer> e : cnt.entrySet()) {
            if (e.getValue() > most) {
                most = e.getValue();
                best = e.getKey();
            }
        }
        return best;
    }

    /**
     * 这一行是不是新段落的头一行。中文正文首行缩进两个字，
     * 所以判据取「比左边距多半个字以上」—— 留半字余量，容忍排版的零点几磅抖动。
     */
    private static boolean isNewParagraph(Line line, int leftEdge, float bodySize) {
        return line.x() - leftEdge >= 0.5f * bodySize;
    }

    private static boolean isSubtitle(String text, float size, float bodySize) {
        if (SECTION_HEAD.matcher(text).matches()
                || SUB_HEAD.matcher(text).matches()
                || NUM_HEAD.matcher(text).matches()) {
            return true;
        }
        // 比正文大一圈、又不长：章名前页、封面这类没进书签的标题
        return size > bodySize + BIG_SIZE && text.length() <= 30 && !text.endsWith("。");
    }

    /** 五个编号族：篇 / 章 / 节 / 一、 / （一）。数组顺序就是层级由浅到深 */
    private static final String[] FAMILIES = {"篇", "章", "节", "一、", "（一）"};
    private static final Pattern[] FAMILY_PATTERNS = {N_PIAN, N_ZHANG, N_JIE, N_DUN, N_KUO};

    /** 这一行属于哪个编号族；-1 = 不是 */
    public static int familyOf(String text) {
        if (text == null || text.isBlank()) {
            return -1;
        }
        for (int i = 0; i < FAMILY_PATTERNS.length; i++) {
            if (FAMILY_PATTERNS[i].matcher(text.strip()).matches()) {
                return i;
            }
        }
        return -1;
    }

    /** 各编号族各命中多少行，顺序同 {@link #FAMILIES}；目录页的小字不算 */
    public static int[] numberingCounts(List<Line> lines, float bodySize) {
        int[] cnt = new int[FAMILY_PATTERNS.length];
        for (Line l : lines) {
            if (l.size() < bodySize * 0.8f) {
                continue;
            }
            int f = familyOf(l.text());
            if (f >= 0) {
                cnt[f]++;
            }
        }
        return cnt;
    }

    /** 编号族的中文名，给页面拼提示用 */
    public static String familyName(int i) {
        return i >= 0 && i < FAMILIES.length ? FAMILIES[i] : "";
    }

    /**
     * 字号切法：字号明显大于正文、又不长的行，按字号档位分层的标题。
     *
     * <p>没有书签、也没有 Word 标题样式时的兜底。它的成败完全看这份文档有没有
     * 做过字号分级 —— 有的书章名与正文同为 15pt（只加粗），这条就一条都认不出来，
     * 于是判为不可用，页面会直说「标题与正文同字号」。
     *
     * <p>档位要求出现三次以上才算一层，避免把封面、扉页上零散的特大标题当成第 1 层。
     */
    private static Map<Integer, Toc> fontTitles(List<Line> lines, float bodySize) {
        Map<Float, List<Integer>> bySize = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (!titleish(l, bodySize)) {
                continue;
            }
            bySize.computeIfAbsent(round1(l.size()), k -> new ArrayList<>()).add(i);
        }
        List<Float> tiers = new ArrayList<>();
        for (Map.Entry<Float, List<Integer>> e : bySize.entrySet()) {
            if (e.getValue().size() >= 3) {
                tiers.add(e.getKey());
            }
        }
        tiers.sort(Comparator.reverseOrder());
        Map<Integer, Toc> out = new HashMap<>();
        for (int k = 0; k < tiers.size() && k < FONT_MAX_LEVEL; k++) {
            for (int i : bySize.get(tiers.get(k))) {
                Line l = lines.get(i);
                out.put(i, new Toc(l.text(), k + 1, l.page(), i));
            }
        }
        return pruneDuplicates(out);
    }

    /** 编号切法：整行就是「第X章」「第X节」「一、」「（一）」的当标题 */
    private static Map<Integer, Toc> numberingTitles(List<Line> lines, float bodySize) {
        int[] cnt = numberingCounts(lines, bodySize);
        int[] levelOf = new int[FAMILIES.length];
        int lv = 0;
        for (int f = 0; f < cnt.length; f++) {
            levelOf[f] = cnt[f] > 0 ? ++lv : 0;
        }
        if (lv == 0) {
            return Map.of();
        }
        Map<Integer, Toc> out = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            // 目录页整页是小字，同一条标题在目录里也有一份，认进来就会重复切一次
            if (l.size() < bodySize * 0.8f) {
                continue;
            }
            int f = familyOf(l.text());
            if (f >= 0 && levelOf[f] > 0) {
                out.put(i, new Toc(l.text(), levelOf[f], l.page(), i));
            }
        }
        return pruneDuplicates(out);
    }

    /**
     * 同名标题只留一个。
     *
     * <p>书的目录页会把每个章节名再列一遍。目录条目字号往往只比正文小一点点
     * （这本书正文 15pt、目录 11~14pt），仍在「够大」的范围里，于是同一个标题被认两次，
     * 切出来的清单里一半是「只有标题、没有正文」的空份 —— 实测 126 份里有 63 份是这样。
     *
     * <p>判据不看字号、不看页码：<b>真标题后面跟着正文</b>（离下一个标题很远），
     * <b>目录条目后面紧跟着下一条</b>。同名里取跨度最大的那个。
     */
    private static Map<Integer, Toc> pruneDuplicates(Map<Integer, Toc> raw) {
        if (raw.size() < 2) {
            return raw;
        }
        List<Integer> idx = new ArrayList<>(raw.keySet());
        idx.sort(Integer::compareTo);
        Map<String, Integer> keep = new HashMap<>();
        Map<String, Integer> span = new HashMap<>();
        for (int k = 0; k < idx.size(); k++) {
            int at = idx.get(k);
            int next = k + 1 < idx.size() ? idx.get(k + 1) : at + 200;
            String key = norm(raw.get(at).title());
            int gap = next - at;
            Integer old = span.get(key);
            if (old == null || gap > old) {
                span.put(key, gap);
                keep.put(key, at);
            }
        }
        Map<Integer, Toc> out = new HashMap<>();
        for (int at : keep.values()) {
            out.put(at, raw.get(at));
        }
        return out;
    }

    /** 一行像不像标题：不算图题、不是整句话、字号大于正文一截、也不长 */
    private static boolean titleish(Line l, float bodySize) {
        String t = l.text();
        if (t.length() > 30 || t.endsWith("。") || CAPTION.matcher(t).find()) {
            return false;
        }
        return l.size() >= bodySize * TITLE_SIZE;
    }

    private static float round1(float v) {
        return Math.round(v * 10f) / 10f;
    }

    // ------------------------------------------------------------ 内部

    private record PicRef(int width, int height) {
    }

    private static List<PicRef> imagesOf(PDPage page) {
        List<PicRef> out = new ArrayList<>();
        PDResources res = page.getResources();
        if (res == null) {
            return out;
        }
        for (var name : res.getXObjectNames()) {
            try {
                PDXObject x = res.getXObject(name);
                if (x instanceof PDImageXObject img) {
                    out.add(new PicRef(img.getWidth(), img.getHeight()));
                }
            } catch (IOException ignored) {
                // 同上
            }
        }
        return out;
    }

    /**
     * 把书签按顺序绑到行下标。返回「行下标 → 书签」。
     * 没绑上的（纯图片封面、指向不存在的页）直接跳过，不影响其它条目。
     */
    private static Map<Integer, Toc> bind(List<Toc> tocs, List<Line> lines) {
        Map<Integer, Toc> out = new HashMap<>();
        int cursor = 0;
        for (Toc t : tocs) {
            String want = norm(t.title());
            if (want.isEmpty()) {
                continue;
            }
            int from = cursor;
            while (from < lines.size() && lines.get(from).page() < t.page()) {
                from++;
            }
            int found = -1;
            int limit = Math.min(from + MATCH_WINDOW, lines.size());
            for (int i = from; i < limit; i++) {
                String got = norm(lines.get(i).text());
                if (got.equals(want) || got.startsWith(want)) {
                    found = i;
                    break;
                }
            }
            if (found < 0) {
                // 标题在 PDF 里被断成两行时会取不到整串，退一步找「上一行 + 本行」拼起来
                for (int i = from; i + 1 < limit; i++) {
                    String two = norm(lines.get(i).text()) + norm(lines.get(i + 1).text());
                    if (two.equals(want) || two.startsWith(want)) {
                        found = i;
                        break;
                    }
                }
            }
            if (found >= 0) {
                out.put(found, t);
                cursor = found;
            }
        }
        return out;
    }

    private static void walk(PDOutlineNode node, int depth, PDDocument doc, List<Toc> out) {
        for (PDOutlineItem it = node.getFirstChild(); it != null; it = it.getNextSibling()) {
            int page = 0;
            try {
                PDPage pg = it.findDestinationPage(doc);
                if (pg != null) {
                    page = doc.getPages().indexOf(pg) + 1;
                }
            } catch (Exception ignored) {
                // 没指到页的书签当不了切点，跳过
            }
            String title = it.getTitle();
            if (page > 0 && title != null && !title.isBlank()) {
                out.add(new Toc(title.strip(), depth + 1, page, out.size()));
            }
            if (it.getFirstChild() != null) {
                walk(it, depth + 1, doc, out);
            }
        }
    }

    private static void flush(List<KbOutline.Block> blocks, StringBuilder para) {
        if (para.length() == 0) {
            return;
        }
        String s = para.toString().strip();
        para.setLength(0);
        if (!s.isEmpty()) {
            blocks.add(KbOutline.Block.text(blocks.size(), s));
        }
    }

    /** 孤立的页码行：纯数字且不超过 4 位 */
    private static boolean isPageNumber(String s) {
        if (s.length() > 4) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return !s.isEmpty();
    }

    static String norm(String s) {
        return s == null ? "" : s.replaceAll("[\\s\\u3000]", "");
    }
}
