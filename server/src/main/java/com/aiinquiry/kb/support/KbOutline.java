package com.aiinquiry.kb.support;

import java.util.ArrayList;
import java.util.List;

/**
 * 「一份文档按标题层级能拆成几份」的唯一口径。
 *
 * <p>docx 和 pdf 的取结构方式完全不同（一个读 Word 大纲级别，一个读书签），
 * 但**算区间、拼标题路径、数子标题、推荐层级**这几件事必须一模一样 ——
 * 否则同一本书换个格式上传，拆出来的份数和路径就变了。
 *
 * <p>所以这里只管「一串已经按阅读顺序排好的块」，谁把块凑出来的不关心：
 * 块 = 标题行 / 正文段 / 待识别的图片。区间一律用块下标，左闭右开。
 */
public final class KbOutline {

    private KbOutline() {
    }

    /** 正文段 */
    public static final int KIND_TEXT = 0;
    /** 标题行，level 从 1 开始 */
    public static final int KIND_TITLE = 1;
    /** 图片（表格截图），生成时再决定是识别成表格还是留占位说明 */
    public static final int KIND_IMAGE = 2;
    /**
     * 节内小标题：【病因病机】【辨证论治】【临证要点】这类。
     *
     * <p><b>刻意不给它 level</b>：章节层级只认书签（或 Word 大纲），
     * 这些小标题要是也进层级统计，推荐层级会被拉到第 4、5 层，
     * 一份教材就从「80 份」变成几百份。它只负责在正文里立一个锚点，
     * 让切片器知道「这里是病机段 / 这里是治法段」。
     */
    public static final int KIND_SUBTITLE = 3;
    /** 图题、表题（图4-1 xxx、表4-1 xxx），小字居中，单独成段 */
    public static final int KIND_CAPTION = 4;

    /** 一个块。index 是它在自己那串里的位置，与调用方的取用方式一致 */
    public record Block(int index, int kind, int level, String text, int chars) {

        public static Block text(int index, String text) {
            String t = text == null ? "" : text.strip();
            return new Block(index, KIND_TEXT, 0, t, KbSplitter.count(t));
        }

        public static Block title(int index, int level, String text) {
            String t = text == null ? "" : text.strip();
            return new Block(index, KIND_TITLE, level, t, KbSplitter.count(t));
        }

        public static Block image(int index, String note) {
            return new Block(index, KIND_IMAGE, 0, note == null ? "" : note, 0);
        }

        public static Block subtitle(int index, String text) {
            String t = text == null ? "" : text.strip();
            return new Block(index, KIND_SUBTITLE, 0, t, KbSplitter.count(t));
        }

        public static Block caption(int index, String text) {
            String t = text == null ? "" : text.strip();
            return new Block(index, KIND_CAPTION, 0, t, KbSplitter.count(t));
        }

        /** 只有「章节标题」算层级标题，小标题和图表题不算 */
        public boolean isTitle() {
            return kind == KIND_TITLE && level > 0;
        }

        public boolean isSubtitle() {
            return kind == KIND_SUBTITLE;
        }

        public boolean isCaption() {
            return kind == KIND_CAPTION;
        }
    }

    /** 拆出来的一份，start/end 是块下标区间 */
    public record Section(int seq, int start, int end, String title, int level,
                          String path, int chars, int childCount, String preview) {
    }

    /** 某一层的统计，给「换一层重扫」的选择器用 */
    public record LevelStat(int level, int count, int withChild, int avgChars, double coverage) {
    }

    public record Outline(int maxLevel, List<LevelStat> levels, int pickedLevel,
                          List<Section> sections, List<String> warnings) {
    }

    // ------------------------------------------------------------ 对外

    /**
     * @param text 全文纯文本，只用来兜底判断「有没有取到文字」
     * @param level 指定按第几层拆；null = 自动推荐
     */
    public static Outline build(List<Block> blocks, Integer level, String text) {
        int maxLevel = 0;
        for (Block b : blocks) {
            if (b.isTitle()) {
                maxLevel = Math.max(maxLevel, b.level());
            }
        }
        List<String> warnings = new ArrayList<>();

        List<LevelStat> stats = new ArrayList<>();
        int totalChars = 0;
        for (Block b : blocks) {
            totalChars += b.chars();
        }
        for (int lv = 1; lv <= maxLevel; lv++) {
            List<Section> sec = sectionsOf(blocks, lv);
            int withChild = 0;
            int chars = 0;
            for (Section s : sec) {
                if (s.childCount() > 0) {
                    withChild++;
                }
                chars += s.chars();
            }
            double coverage = totalChars == 0 ? 0 : (double) chars / totalChars;
            stats.add(new LevelStat(lv, sec.size(), withChild,
                    sec.isEmpty() ? 0 : chars / sec.size(), coverage));
        }

        int picked = level != null && level >= 1 && level <= Math.max(1, maxLevel)
                ? level
                : recommend(stats);
        if (level != null && level > maxLevel && maxLevel > 0) {
            warnings.add("这份文档只有 " + maxLevel + " 层标题，按第 " + maxLevel + " 层拆");
        }

        List<Section> sections = sectionsOf(blocks, picked);
        if (sections.isEmpty()) {
            warnings.add("第 " + picked + " 层没有识别到标题，这份文档可能没有做分节，先把结构整理清楚再上传");
        } else if (sections.size() < 3) {
            warnings.add("只识别出 " + sections.size() + " 个主标题，拆分意义不大，可直接按整篇切片");
        } else if (sections.size() > 300) {
            warnings.add("识别出 " + sections.size() + " 份，数量偏多，确认前建议换上一层标题看看");
        }
        int noBody = 0;
        for (Section s : sections) {
            if (s.chars() < 60) {
                noBody++;
            }
        }
        if (noBody > 0) {
            warnings.add(noBody + " 份几乎没有正文（多半是书名、章名这类只占一行的标题），默认不勾选");
        }
        if (maxLevel == 0) {
            warnings.add("整篇没有标题层级，无法按结构拆分。请先在 Word 里给各级标题设置「标题 1/2/3」样式，"
                    + "或给 PDF 加上书签目录");
        }
        if (text != null && KbSplitter.count(text) == 0) {
            warnings.add("正文取不到文字，确认文件没有加密，或者是纯扫描件（需要 OCR）");
        }
        return new Outline(maxLevel, stats, picked, sections, warnings);
    }

    /** 一份子文档超过这么多字，说明这一层切出来还是「一整章」，不是一段可独立处理的内容 */
    private static final int TOO_BIG_CHARS = 20000;

    /** 往下走时要求这层至少覆盖全书这么多内容，否则说明标题只标了零散几处，切下去会漏 */
    private static final double MIN_COVERAGE = 0.6;

    /**
     * 推荐层级。两步：
     *
     * <p><b>第一步</b>取「过半条目还带子标题」的最深一层 —— 这条对 Word 最准，
     * 因为作者会在每节下面再设小标题。一个层级都不满足时，退回条目最多的那层。
     *
     * <p><b>第二步</b>看这一层「一份有多大」。教材的章往往三万字，按章拆等于没拆，
     * 而 PDF 的书签常只标到「节」（病名下面的【病因病机】不是书签，看着像没有子标题），
     * 第一步就会错停在「章」。所以一份超过两万字时往下走一层，
     * 但要求那一层还能覆盖全书大半内容，避免走到「一、二、三」这种碎片层。
     */
    public static int recommend(List<LevelStat> stats) {
        int base = 0;
        for (LevelStat s : stats) {
            if (s.count() >= 3 && s.withChild() * 2 >= s.count() && s.level() > base) {
                base = s.level();
            }
        }
        if (base == 0) {
            LevelStat top = null;
            for (LevelStat s : stats) {
                if (top == null || s.count() > top.count()) {
                    top = s;
                }
            }
            return top == null ? 1 : top.level();
        }

        LevelStat picked = null;
        for (LevelStat s : stats) {
            if (s.level() == base) {
                picked = s;
            }
        }
        if (picked == null || picked.avgChars() <= TOO_BIG_CHARS) {
            return base;
        }
        for (LevelStat s : stats) {
            if (s.level() > base && s.count() >= 3 && s.avgChars() > 0
                    && s.avgChars() <= TOO_BIG_CHARS && s.coverage() >= MIN_COVERAGE) {
                return s.level();
            }
        }
        return base;
    }

    /** 按某层切出各份的区间、标题、路径 */
    public static List<Section> sectionsOf(List<Block> blocks, int level) {
        List<Integer> starts = new ArrayList<>();
        for (int i = 0; i < blocks.size(); i++) {
            Block b = blocks.get(i);
            if (b.isTitle() && b.level() == level) {
                starts.add(i);
            }
        }
        List<Section> out = new ArrayList<>();
        String[] ancestors = new String[level + 1];
        int cursor = 0;
        for (int k = 0; k < starts.size(); k++) {
            int start = starts.get(k);
            // 路径：把这段之前出现过的、更浅一级的标题攒起来
            for (int i = cursor; i < start; i++) {
                Block b = blocks.get(i);
                int lv = b.level();
                if (b.isTitle() && lv < level) {
                    ancestors[lv] = b.text();
                    for (int deeper = lv + 1; deeper <= level; deeper++) {
                        ancestors[deeper] = null;
                    }
                }
            }
            cursor = start;
            int end = blocks.size();
            for (int i = start + 1; i < blocks.size(); i++) {
                Block b = blocks.get(i);
                if (b.isTitle() && b.level() <= level) {
                    end = i;
                    break;
                }
            }
            int chars = 0;
            int children = 0;
            StringBuilder pv = new StringBuilder();
            for (int i = start; i < end; i++) {
                Block b = blocks.get(i);
                chars += b.chars();
                if (b.isTitle() && b.level() > level) {
                    children++;
                }
                if (pv.length() < 700 && b.kind() != KIND_IMAGE && !b.text().isBlank()) {
                    pv.append(b.text()).append('\n');
                }
            }
            List<String> parts = new ArrayList<>();
            for (int i = 1; i < level; i++) {
                if (ancestors[i] != null && !ancestors[i].isBlank()) {
                    parts.add(ancestors[i]);
                }
            }
            String title = KbSplitter.cleanTitle(blocks.get(start).text());
            if (!title.isBlank()) {
                parts.add(blocks.get(start).text());
            }
            out.add(new Section(out.size() + 1, start, end, title, level,
                    String.join("/", parts), chars, children, cut(pv.toString(), 700)));
        }
        return out;
    }

    private static String cut(String s, int max) {
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
