package com.aiinquiry.kb.support;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 决定「这份文档该按什么切」。
 *
 * <p><b>为什么不是写死一条规则</b>：拆分的边界有好几种来源 —— 书签、Word 标题样式、
 * 字号层级、正文编号。哪一条能用，取决于这份文档自己的版式。原来写死「PDF 走书签」，
 * 一本没有书签的 PDF 撞上来只能报错；写死「Word 走标题样式」，一份没设样式的稿子
 * 就只能整篇一份。换成「每种切法都真的试一遍、量化打分、并排摆在人面前」，
 * 换任何一本书都不用改代码。
 *
 * <p><b>为什么不交给模型判断</b>：模型说「建议按第 3 层切」是没法复核的 ——
 * 出了错不知道是哪一步错，也没法解释给人听。这里的分数全部来自可数的东西：
 * 切出几份、一份平均多少字、最小的一份多少字、多少正文落进了份里、标题在原文里
 * 找到落点的比例。页面能显示「因为它覆盖 99%、平均 6.5 千字」这种话。
 *
 * <p>打分只是排序建议，最终由人点选。选中的那一种连同层级写进任务表，
 * 生成阶段按同一套切法重算一遍区间，保证「预览看到的就是生成出来的」。
 */
public final class KbSplitPlanner {

    private KbSplitPlanner() {
    }

    /** 书签（PDF） */
    public static final String BOOKMARK = "bookmark";
    /** Word 标题样式与大纲级别（docx） */
    public static final String STYLE = "style";
    /** 字号层级（两者都能用，PDF 已实现） */
    public static final String FONT = "font";
    /** 正文编号：第X篇 / 第X章 / 第X节 / 一、 / （一） */
    public static final String NUMBERING = "numbering";

    /** 一条能试的切法：切出来的块 + 结构统计 */
    public record Candidate(String code, String name, String basis,
                            boolean available, String reason,
                            List<KbOutline.Block> blocks,
                            KbOutline.Outline outline,
                            double anchorRate) {

        static Candidate missing(String code, String name, String basis, String reason) {
            return new Candidate(code, name, basis, false, reason, List.of(), null, 0);
        }
    }

    /** 体检结果 + 所有试过的切法 */
    public record Plan(KbSplitSignals signals, List<Candidate> candidates) {

        /** 能用的那些，按分数从高到低 */
        public List<Candidate> usable() {
            List<Candidate> out = new ArrayList<>();
            for (Candidate c : candidates) {
                if (c.available()) {
                    out.add(c);
                }
            }
            out.sort(Comparator
                    .comparingInt((Candidate c) -> score(c))
                    .reversed()
                    .thenComparingInt(c -> priority(c.code())));
            return out;
        }

        /** 建议用的那一种；一种都用不了时返回 null */
        public Candidate picked() {
            List<Candidate> u = usable();
            return u.isEmpty() ? null : u.get(0);
        }

        public Candidate byCode(String code) {
            for (Candidate c : candidates) {
                if (c.code().equals(code)) {
                    return c;
                }
            }
            return null;
        }

        /** 页面上的「拆分方式」卡片 */
        public List<KbSplitStrategy> strategies() {
            List<Candidate> ordered = new ArrayList<>(candidates);
            ordered.sort(Comparator
                    .comparing((Candidate c) -> !c.available())
                    .thenComparingInt(c -> -score(c))
                    .thenComparingInt(c -> priority(c.code())));
            List<KbSplitStrategy> out = new ArrayList<>(ordered.size());
            for (Candidate c : ordered) {
                out.add(toStrategy(c));
            }
            return out;
        }
    }

    // ------------------------------------------------------------ 对外

    public static Plan planPdf(Path pdf) throws IOException {
        KbPdfOutline.Doc doc = KbPdfOutline.read(pdf);
        List<KbPdfOutline.Line> lines = doc.lines();
        float bodySize = KbPdfOutline.bodySizeOf(lines);

        KbSplitSignals signals = signalsOf(doc, bodySize);

        List<Candidate> cands = new ArrayList<>(3);

        // 1) 书签。正式出版物最可靠的一条
        if (signals.bookmarkCount() > 0) {
            List<KbOutline.Block> blocks = KbPdfOutline.assemble(doc, KbPdfOutline.BY_BOOKMARK);
            int titles = 0;
            for (KbOutline.Block b : blocks) {
                if (b.isTitle()) {
                    titles++;
                }
            }
            double anchor = Math.min(1.0, titles / (double) signals.bookmarkCount());
            cands.add(new Candidate(BOOKMARK, "书签目录",
                    "读 PDF 左侧的目录书签，编辑做进去的层级",
                    true, "", blocks, KbOutline.build(blocks, null, null), anchor));
        } else {
            cands.add(Candidate.missing(BOOKMARK, "书签目录",
                    "读 PDF 左侧的目录书签，编辑做进去的层级",
                    "这份 PDF 没有书签目录，用不了"));
        }

        // 2) 字号。没有书签时的第一兜底
        List<KbOutline.Block> byFont = KbPdfOutline.assemble(doc, KbPdfOutline.BY_FONT);
        KbOutline.Outline fontOutline = KbOutline.build(byFont, null, null);
        if (fontOutline.maxLevel() > 0) {
            cands.add(new Candidate(FONT, "字号层级", "标题字号比正文大一圈，按字号分档",
                    true, "", byFont, fontOutline, 1));
        } else {
            cands.add(Candidate.missing(FONT, "字号层级", "标题字号比正文大一圈，按字号分档",
                    "这份文档的标题与正文同字号，认不出来"));
        }

        // 3) 编号。正文里写着「第X章 / 第X节」就不用费劲猜排版
        List<KbOutline.Block> byNum = KbPdfOutline.assemble(doc, KbPdfOutline.BY_NUMBERING);
        KbOutline.Outline numOutline = KbOutline.build(byNum, null, null);
        if (numOutline.maxLevel() > 0) {
            cands.add(new Candidate(NUMBERING, "正文编号", "按正文里的「第X章 / 第X节 / 一、」切",
                    true, "", byNum, numOutline, 1));
        } else {
            cands.add(Candidate.missing(NUMBERING, "正文编号", "按正文里的「第X章 / 第X节 / 一、」切",
                    "正文里没有成规模的章节编号"));
        }

        return new Plan(signals, cands);
    }

    public static Plan planDocx(Path docx, String text) throws IOException {
        List<KbOutline.Block> blocks = KbDocxOutline.readBlocks(docx);
        KbOutline.Outline outline = KbOutline.build(blocks, null, text);

        KbSplitSignals signals = new KbSplitSignals("docx", 0, count(blocks), 0,
                0, 0, outline.maxLevel(), 0, List.of(), "",
                "Word 文档 · " + count(blocks) + " 字 · 标题 " + outline.maxLevel() + " 层");

        List<Candidate> cands = new ArrayList<>(2);
        if (outline.maxLevel() > 0) {
            cands.add(new Candidate(STYLE, "标题样式", "读 Word 的标题样式与大纲级别",
                    true, "", blocks, outline, 1));
        } else {
            cands.add(Candidate.missing(STYLE, "标题样式", "读 Word 的标题样式与大纲级别",
                    "这份 Word 没有设置标题样式，也没有加粗分级"));
        }

        List<KbOutline.Block> byNum = renumber(blocks);
        if (byNum != null) {
            KbOutline.Outline numOutline = KbOutline.build(byNum, null, text);
            cands.add(new Candidate(NUMBERING, "正文编号", "按正文里的「第X章 / 第X节 / 一、」切",
                    numOutline.maxLevel() > 0, numOutline.maxLevel() > 0 ? "" : "编号没有成规模的层级",
                    byNum, numOutline, 1));
        } else {
            cands.add(Candidate.missing(NUMBERING, "正文编号", "按正文里的「第X章 / 第X节 / 一、」切",
                    "正文里没有成规模的章节编号"));
        }

        return new Plan(signals, cands);
    }

    /** 某条切法在某一层的区间。层级超出范围就退回它自己推荐的那一层 */
    public static List<KbOutline.Section> sectionsAt(Candidate c, Integer level) {
        if (c == null || c.outline() == null) {
            return List.of();
        }
        int lv = level == null || level < 1 || level > Math.max(1, c.outline().maxLevel())
                ? c.outline().pickedLevel()
                : level;
        return KbOutline.sectionsOf(c.blocks(), lv);
    }

    /** 一条切法的量化结果，打分和页面展示共用同一份数字 */
    private record Stat(int count, int avg, int min, int max, double coverage, int healthy) {
    }

    private static Stat statOf(Candidate c) {
        List<KbOutline.Section> sec = KbOutline.sectionsOf(c.blocks(), c.outline().pickedLevel());
        int total = 0;
        for (KbOutline.Block b : c.blocks()) {
            total += b.chars();
        }
        int chars = 0;
        int min = Integer.MAX_VALUE;
        int max = 0;
        int healthy = 0;
        for (KbOutline.Section s : sec) {
            chars += s.chars();
            min = Math.min(min, s.chars());
            max = Math.max(max, s.chars());
            // 「一份能独立看」的区间：少于 500 字基本只剩标题，多于 3 万字等于没切开
            if (s.chars() >= 500 && s.chars() <= 30000) {
                healthy++;
            }
        }
        int count = sec.size();
        return new Stat(count,
                count == 0 ? 0 : chars / count,
                count == 0 ? 0 : min,
                max,
                total == 0 ? 0 : Math.min(1.0, chars / (double) total),
                healthy);
    }

    /** 打分：0~100。只有客观数字，没有偏好 */
    public static int score(Candidate c) {
        if (!c.available() || c.outline() == null) {
            return 0;
        }
        Stat st = statOf(c);
        if (st.count() == 0) {
            return 0;
        }
        int s = 0;

        // ① 份数：3~300 之间算正常。少于 3 份没有拆的意义，多于 300 份切成碎末
        if (st.count() >= 3 && st.count() <= 300) {
            s += 30;
        } else if (st.count() < 3) {
            s += st.count() * 8;
        } else {
            s += Math.max(0, 30 - (st.count() - 300) / 20);
        }

        // ② 粒度：一份 2 千到 1.2 万字最好读。太小的只是一截标题，太大的等于没拆
        if (st.avg() >= 2000 && st.avg() <= 12000) {
            s += 30;
        } else if (st.avg() < 2000) {
            s += Math.max(0, 30 * (st.avg() - 500) / 1500);
        } else {
            s += Math.max(0, (int) (30L * (40000 - st.avg()) / 28000));
        }

        // ③ 健康份占比：真正落进「一份能独立看」区间的有几成
        s += Math.round(15f * st.healthy() / st.count());

        // ④ 覆盖率：有多少正文真的落进了某一份（漏在封面、前言里的不算）
        s += Math.round(15f * (float) st.coverage());

        // ⑤ 落位率：标题在原文里找不找得到
        s += Math.round(10f * (float) Math.min(1.0, c.anchorRate()));

        return Math.max(0, Math.min(100, s));
    }

    /** 同样分数时的排序：书签 > Word 样式 > 编号 > 字号。越靠前越「有据可依」 */
    static int priority(String code) {
        return switch (code) {
            case BOOKMARK -> 0;
            case STYLE -> 1;
            case NUMBERING -> 2;
            case FONT -> 3;
            default -> 9;
        };
    }

    // ------------------------------------------------------------ 内部

    private static KbSplitStrategy toStrategy(Candidate c) {
        if (!c.available() || c.outline() == null) {
            return KbSplitStrategy.unavailable(c.code(), c.name(), c.basis(), c.reason());
        }
        KbOutline.Outline o = c.outline();
        Stat st = statOf(c);
        return new KbSplitStrategy(c.code(), c.name(), c.basis(), true, "",
                st.count(), st.avg(), st.min(), st.max(),
                round2(st.coverage()), round3(c.anchorRate()), score(c),
                o.pickedLevel(), o.maxLevel(), o.levels());
    }

    private static KbSplitSignals signalsOf(KbPdfOutline.Doc doc, float bodySize) {
        List<KbPdfOutline.Line> lines = doc.lines();
        int chars = 0;
        Map<Float, Integer> bySize = new LinkedHashMap<>();
        for (KbPdfOutline.Line l : lines) {
            chars += l.text().length();
            bySize.merge(Math.round(l.size() * 10f) / 10f, l.text().length(), Integer::sum);
        }
        List<Map.Entry<Float, Integer>> tiers = new ArrayList<>(bySize.entrySet());
        tiers.sort((a, b) -> b.getValue() - a.getValue());
        List<KbSplitSignals.Tier> sizeTiers = new ArrayList<>();
        Map<Float, Integer> lineCnt = new LinkedHashMap<>();
        for (KbPdfOutline.Line l : lines) {
            lineCnt.merge(Math.round(l.size() * 10f) / 10f, 1, Integer::sum);
        }
        for (int i = 0; i < tiers.size() && i < 4; i++) {
            float sz = tiers.get(i).getKey();
            sizeTiers.add(new KbSplitSignals.Tier(sz, lineCnt.getOrDefault(sz, 0),
                    Math.abs(sz - bodySize) < 0.6f));
        }

        int[] num = KbPdfOutline.numberingCounts(lines, bodySize);
        StringBuilder nb = new StringBuilder();
        for (int i = 0; i < num.length; i++) {
            if (num[i] > 0) {
                if (nb.length() > 0) {
                    nb.append(" / ");
                }
                nb.append(KbPdfOutline.familyName(i)).append(' ').append(num[i]).append(" 条");
            }
        }

        int bmLevels = 0;
        for (KbPdfOutline.Toc t : doc.tocs()) {
            bmLevels = Math.max(bmLevels, t.level());
        }

        String note = "PDF " + doc.pageCount() + " 页 · "
                + (doc.tocs().isEmpty() ? "无书签" : "书签 " + doc.tocs().size() + " 条 " + bmLevels + " 级")
                + " · 正文 " + String.format("%.1f", bodySize) + "pt"
                + (doc.pics().isEmpty() ? "" : " · " + doc.pics().size() + " 张图");

        return new KbSplitSignals("pdf", doc.pageCount(), chars, doc.pics().size(),
                doc.tocs().size(), bmLevels, 0,
                indentTiers(lines, bodySize), sizeTiers, nb.toString(), note);
    }

    /** 正文有几种左边界：通常是「续行顶格 + 首行缩进两字」两档 */
    private static int indentTiers(List<KbPdfOutline.Line> lines, float bodySize) {
        Map<Integer, Integer> cnt = new LinkedHashMap<>();
        for (KbPdfOutline.Line l : lines) {
            if (Math.abs(l.size() - bodySize) < 0.6f) {
                cnt.merge(Math.round(l.x()), 1, Integer::sum);
            }
        }
        int tiers = 0;
        for (int v : cnt.values()) {
            if (v >= lines.size() / 100) {
                tiers++;
            }
        }
        return tiers;
    }

    private static int count(List<KbOutline.Block> blocks) {
        int n = 0;
        for (KbOutline.Block b : blocks) {
            n += b.chars();
        }
        return n;
    }

    /**
     * 按正文编号重排标题：Word 里没设标题样式、但正文写了「第X章」的，靠这条也能拆。
     *
     * <p>原来靠样式认出来的标题降级成「小标题」而不是丢掉 —— 它是切片锚点，
     * 丢了就成了连续正文。块的顺序和下标一律不动：生成时是按 bodyElements 下标
     * 去原件里取 XML 的，错一位整份内容就串了。
     */
    private static List<KbOutline.Block> renumber(List<KbOutline.Block> blocks) {
        int[] cnt = new int[5];
        for (KbOutline.Block b : blocks) {
            int f = KbPdfOutline.familyOf(b.text());
            if (f >= 0) {
                cnt[f]++;
            }
        }
        int[] levelOf = new int[5];
        int lv = 0;
        for (int f = 0; f < cnt.length; f++) {
            levelOf[f] = cnt[f] > 0 ? ++lv : 0;
        }
        if (lv == 0) {
            return null;
        }
        List<KbOutline.Block> out = new ArrayList<>(blocks.size());
        for (int i = 0; i < blocks.size(); i++) {
            KbOutline.Block b = blocks.get(i);
            int f = KbPdfOutline.familyOf(b.text());
            if (f >= 0 && levelOf[f] > 0) {
                out.add(KbOutline.Block.title(i, levelOf[f], b.text()));
            } else if (b.isTitle()) {
                out.add(KbOutline.Block.subtitle(i, b.text()));
            } else {
                out.add(b);
            }
        }
        return out;
    }

    private static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000) / 1000.0;
    }
}
