package com.aiinquiry.kb.support;

import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTcPr;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * 按 Word 自己的标题层级把一份 docx 拆成多份。
 *
 * <p><b>为什么不猜排版</b>：教材的标题在 Word 里本来就带大纲级别（outlineLvl），
 * 这是作者在编辑器里亲口说过「这一行是第几级标题」的地方，比任何正则都准。
 * 只有没设大纲级别的文档才退回「样式名 → 加粗 + 字号」。
 *
 * <p><b>怎么判「按第几层拆」</b>：不认病名，只看哪个层级的条目还是「一份完整的小文档」——
 * 也就是它下面还有子标题。取满足「过半条目带子标题」的最深一层：
 * 再往下一层就是叶子段落，切出来会碎成一句一句；往上一层往往是「章」，一份五万字。
 *
 * <p><b>怎么生成子文件</b>：复制原件后删掉不在区间里的段落，而不是重新生成。
 * 重新生成会把表格、字体、图片全丢掉 —— 教材里「证型—主症」很多是表格排的。
 */
public final class KbDocxOutline {

    private KbDocxOutline() {
    }

    // ------------------------------------------------------------ 对外

    /**
     * @param text 已经由 {@link DocumentTextExtractor} 抽出来的纯文本，只用来兜底定字数
     * @param level 指定按第几层拆；null = 自动推荐
     */
    public static KbOutline.Outline analyze(Path docx, String text, Integer level) {
        List<KbOutline.Block> blocks;
        try {
            blocks = readBlocks(docx);
        } catch (IOException e) {
            throw new IllegalStateException("读不出这份 Word 的结构：" + e.getMessage(), e);
        }
        return KbOutline.build(blocks, level, text);
    }

    // ------------------------------------------------------------ 读结构

    /** 一个段落是几级标题；0 = 正文 */
    static int levelOf(XWPFDocument doc, XWPFParagraph p) {
        // 1) 大纲级别：Word 里明确设的，最可信。Word 的 9 = 正文
        CTPPr pPr = p.getCTP().getPPr();
        if (pPr != null && pPr.isSetOutlineLvl()) {
            BigInteger v = pPr.getOutlineLvl().getVal();
            if (v != null) {
                int n = v.intValue();
                if (n >= 0 && n <= 5) {
                    return n + 1;
                }
                if (n == 9) {
                    return 0;
                }
            }
        }
        // 2) 样式：中文版 Word 的样式 ID 常是 "1"/"2"，得翻出显示名才知道是「标题 1」
        String sid = p.getStyle();
        if (sid != null && !sid.isBlank()) {
            String name = sid;
            if (doc.getStyles() != null) {
                XWPFStyle st = doc.getStyles().getStyle(sid);
                if (st != null && st.getName() != null) {
                    name = st.getName();
                }
            }
            String s = name.replace(" ", "").toLowerCase();
            if (s.contains("heading") || s.contains("标题") || s.matches("^\\d$")) {
                for (int i = 1; i <= 5; i++) {
                    if (s.contains(String.valueOf(i))) {
                        return i;
                    }
                }
                if (s.equals("heading") || s.equals("标题") || s.matches("^\\d$")) {
                    return 1;
                }
                return 2;
            }
        }
        // 3) 整段加粗 + 字号比正文大：没设大纲也要能拆
        boolean any = false;
        boolean allBold = true;
        double size = 0;
        for (XWPFRun r : p.getRuns()) {
            String rt = r.toString();
            if (rt == null || rt.isBlank()) {
                continue;
            }
            any = true;
            if (!r.isBold()) {
                allBold = false;
            }
            Double fs = r.getFontSizeAsDouble();
            if (fs != null && fs > size) {
                size = fs;
            }
        }
        if (!any || !allBold) {
            return 0;
        }
        if (size >= 17) {
            return 1;
        }
        if (size >= 14) {
            return 2;
        }
        if (size >= 13) {
            return 3;
        }
        return 0;
    }

    /**
     * 节内小标题的形态判据。
     *
     * <p>为什么必须有这一条：{@link #levelOf} 只认「大纲级别 / 标题样式 / 加粗且字号 ≥13」，
     * 而 PDF 转出来的 docx 里，{@code 【病因病机】}、{@code 1.风寒束表} 是加粗 12pt，
     * 一个都不满足 —— 在切片器眼里整份文档就是 99 段连续正文，按标题切直接失效。
     *
     * <p>所以这里改用**形态**判断，不看字号：整行被【】包住，或以编号开头且不含句读。
     * 不含句读这条是防误伤的闸 —— 正文里的「1.以卫表及鼻咽症状为主，可见恶风…」
     * 也以编号开头，但它有逗号，是句子不是标题。
     */
    private static final java.util.regex.Pattern SUB_HEAD = java.util.regex.Pattern.compile(
            "^(?:【[^】]{1,18}】"
                    + "|[一二三四五六七八九十百]{1,3}[、．.]\\S{0,20}"
                    + "|\\d{1,2}(?:\\.\\d{1,2})*[、．.]\\S{0,20}"
                    + "|[（(][一二三四五六七八九十\\d]{1,3}[）)]\\S{0,20}"
                    + "|[①②③④⑤⑥⑦⑧⑨⑩]\\S{0,20})$");

    /** 图题表题：图4-1 xxx / 表 4-1 xxx */
    private static final java.util.regex.Pattern CAPTION =
            java.util.regex.Pattern.compile("^[图表]\\s*\\d+\\s*[-–—.．]\\s*\\d+");

    /** 段落形态：0 正文 / 1 小标题 / 2 图表题 */
    private static int shapeOf(String t) {
        if (t.isEmpty() || t.length() > 24) {
            return 0;
        }
        if (CAPTION.matcher(t).find()) {
            return 2;
        }
        if (!SUB_HEAD.matcher(t).matches()) {
            return 0;
        }
        // 带句读的一律当正文：「1.以卫表及鼻咽症状为主，可见…」长得像编号标题，其实是句子
        if (t.indexOf('。') >= 0 || t.indexOf('，') >= 0 || t.indexOf('；') >= 0
                || t.indexOf('：') >= 0) {
            return 0;
        }
        return 1;
    }

    /**
     * 读成块序列。切片也要用这一份 —— 同一份 docx，「拆分看到的结构」和
     * 「切片看到的结构」必须是同一个，否则拆出来是 80 份、切片时又认成别的层级。
     */
    public static List<KbOutline.Block> readBlocks(Path docx) throws IOException {
        List<KbOutline.Block> out = new ArrayList<>();
        try (InputStream in = Files.newInputStream(docx);
             XWPFDocument doc = new XWPFDocument(in)) {
            List<IBodyElement> els = doc.getBodyElements();
            for (int i = 0; i < els.size(); i++) {
                IBodyElement el = els.get(i);
                if (el instanceof XWPFParagraph p) {
                    String t = p.getText() == null ? "" : p.getText().strip();
                    int lv = levelOf(doc, p);
                    if (lv > 0) {
                        out.add(KbOutline.Block.title(i, lv, t));
                    } else {
                        out.add(switch (shapeOf(t)) {
                            case 1 -> KbOutline.Block.subtitle(i, t);
                            case 2 -> KbOutline.Block.caption(i, t);
                            default -> KbOutline.Block.text(i, t);
                        });
                    }
                } else if (el instanceof XWPFTable t) {
                    out.add(KbOutline.Block.text(i, tableToMarkdown(t)));
                } else {
                    out.add(KbOutline.Block.text(i, ""));
                }
            }
        }
        return out;
    }

    /**
     * 表格读成 markdown，不拼成一行制表符。
     *
     * <p>拼成「病性\t外邪袭肺…\t素体不强…」之后列归属就没了：
     * 切片里看不出「外邪袭肺」属于实证，检索「实证的病性」时这段文本等于没说。
     * 保留竖线和表头分隔行，行列关系才留得住，展开看也对得上书上的表。
     */
    static String tableToMarkdown(XWPFTable t) {
        List<List<String>> rows = new ArrayList<>();
        for (XWPFTableRow row : t.getRows()) {
            List<String> cells = new ArrayList<>();
            for (XWPFTableCell c : row.getTableCells()) {
                String txt = c.getText() == null ? "" : c.getText();
                cells.add(txt.replace('\n', ' ').replace('|', '／').strip());
                for (int k = 1; k < spanOf(c); k++) {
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
        // 末尾整列为空就砍掉：识别常在表头多补一个空格
        while (cols > 1) {
            boolean allBlank = true;
            for (List<String> r : rows) {
                String v = cols - 1 < r.size() ? r.get(cols - 1) : "";
                if (!v.isEmpty()) {
                    allBlank = false;
                    break;
                }
            }
            if (!allBlank) {
                break;
            }
            cols--;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            sb.append('|');
            for (int c = 0; c < cols; c++) {
                sb.append(' ').append(c < r.size() ? r.get(c) : "").append(" |");
            }
            if (i == 0) {
                sb.append('\n').append('|');
                for (int c = 0; c < cols; c++) {
                    sb.append(" --- |");
                }
            }
            sb.append('\n');
        }
        return sb.toString().strip();
    }

    private static int spanOf(XWPFTableCell c) {
        try {
            CTTcPr pr = c.getCTTc().getTcPr();
            if (pr != null && pr.isSetGridSpan()) {
                BigInteger v = pr.getGridSpan().getVal();
                if (v != null) {
                    return Math.max(1, Math.min(12, v.intValue()));
                }
            }
        } catch (RuntimeException ignore) {
            // 结构异常的表格按 1 列处理，不让整份文档读失败
        }
        return 1;
    }

    // ------------------------------------------------------------ 生成子文件

    /**
     * 批量生成：原件只解析一次，每份只重写 document.xml。
     *
     * <p>一病一份的教材一次要拆六七十份，逐份重新打开 55 万字的 docx 要一分钟，
     * 中间任何一次超时都让整件事白做。这里把正文块的 XML 取出来，按区间拼，
     * 其余 zip 条目（样式、图片、关系）原样复制 —— 图片的 r:embed 编号不变，打开照样有图。
     *
     * <p>遇到段落、表格以外的块（内容控件之类）就不走这条路，退回逐份裁剪：
     * 只认这两种块会把装在控件里的内容整段丢掉，宁慢不丢。
     */
    public static void writeSections(Path src, List<int[]> ranges, List<Path> outs) throws IOException {
        List<String> els = elementXml(src);
        if (els == null) {
            for (int i = 0; i < ranges.size(); i++) {
                writeSection(src, outs.get(i), ranges.get(i)[0], ranges.get(i)[1]);
            }
            return;
        }
        Map<String, byte[]> entries = readZip(src);
        byte[] docBytes = entries.get("word/document.xml");
        if (docBytes == null) {
            throw new IOException("这份 docx 里没有 word/document.xml");
        }
        String xml = new String(docBytes, StandardCharsets.UTF_8);
        int bodyAt = xml.indexOf("<w:body");
        if (bodyAt < 0) {
            throw new IOException("docx 结构不完整，找不到 w:body");
        }
        int headEnd = xml.indexOf('>', bodyAt) + 1;
        String head = xml.substring(0, headEnd);
        // 节属性（纸张、页边距）在 body 末尾，每份都要带上，否则打开是另一套版式
        int sectAt = xml.lastIndexOf("<w:sectPr");
        String tail = sectAt > headEnd ? xml.substring(sectAt) : "</w:body></w:document>";

        for (int i = 0; i < ranges.size(); i++) {
            int start = Math.max(0, Math.min(ranges.get(i)[0], els.size()));
            int end = Math.max(start, Math.min(ranges.get(i)[1], els.size()));
            StringBuilder sb = new StringBuilder(head.length() + tail.length() + 4096);
            sb.append(head);
            for (int k = start; k < end; k++) {
                sb.append(els.get(k));
            }
            sb.append(tail);
            writeZip(entries, "word/document.xml", sb.toString().getBytes(StandardCharsets.UTF_8), outs.get(i));
        }
    }

    /** 正文块按 bodyElements 顺序的 XML；有认不出的块就返回 null，让调用方走慢路 */
    private static List<String> elementXml(Path docx) {
        try (InputStream in = Files.newInputStream(docx);
             XWPFDocument doc = new XWPFDocument(in)) {
            List<IBodyElement> els = doc.getBodyElements();
            List<String> out = new ArrayList<>(els.size());
            for (IBodyElement el : els) {
                if (el instanceof XWPFParagraph p) {
                    out.add(p.getCTP().xmlText());
                } else if (el instanceof XWPFTable t) {
                    out.add(t.getCTTbl().xmlText());
                } else {
                    return null;
                }
            }
            return out;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Map<String, byte[]> readZip(Path src) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipFile zf = new ZipFile(src.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) {
                    continue;
                }
                try (InputStream is = zf.getInputStream(e)) {
                    out.put(e.getName(), is.readAllBytes());
                }
            }
        }
        return out;
    }

    private static void writeZip(Map<String, byte[]> entries, String replaceName,
                                 byte[] replaceWith, Path out) throws IOException {
        Path dir = out.getParent();
        if (dir != null) {
            Files.createDirectories(dir);
        }
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(out))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                if (e.getKey().equals(replaceName)) {
                    continue;
                }
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
            zos.putNextEntry(new ZipEntry(replaceName));
            zos.write(replaceWith);
            zos.closeEntry();
        }
    }

    /**
     * 把 [start, end) 这段正文单独存成一份 docx。
     *
     * <p>做法是「复制整份再删掉区间外的块」，而不是新建文档往里搬 ——
     * 搬过去的东西没有样式表、没有图片关系，打开一看表格全变成一行行文字。
     * 删的时候必须倒序：正序删会让后面的下标整体前移，删到一半就错位。
     */
    public static void writeSection(Path src, Path out, int start, int end) throws IOException {
        try (InputStream in = Files.newInputStream(src);
             XWPFDocument doc = new XWPFDocument(in)) {
            int n = doc.getBodyElements().size();
            for (int i = n - 1; i >= Math.min(end, n); i--) {
                doc.removeBodyElement(i);
            }
            for (int i = Math.min(start, n) - 1; i >= 0; i--) {
                doc.removeBodyElement(i);
            }
            Path dir = out.getParent();
            if (dir != null) {
                Files.createDirectories(dir);
            }
            try (OutputStream os = Files.newOutputStream(out)) {
                doc.write(os);
            }
        }
    }
}
