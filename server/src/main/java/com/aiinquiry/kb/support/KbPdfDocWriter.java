package com.aiinquiry.kb.support;

import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageSz;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 把 PDF 里切出来的一段内容写成一份 docx。
 *
 * <p>和 docx 拆分不是一回事：那边是「复制原件再删」，格式天然保住；
 * 这边的正文本来就没有 Word 样式（PDF 只有排印结果），只能重新排版，
 * 但表格必须是<b>真表格</b>（能选中、能改字），不能是一段竖线文字 —— 下游切片要按表格取行。
 */
public final class KbPdfDocWriter {

    private KbPdfDocWriter() {
    }

    private static final Pattern MD_ROW = Pattern.compile("^\\|.*\\|$");
    private static final Pattern MD_SEP = Pattern.compile("^\\|(\\s*:?-{2,}:?\\s*\\|)+\\s*$");

    /**
     * @param blocks  这一份要写的内容（区间内的块，按顺序）
     * @param ocr     IMAGE 块的识别结果，按 IMAGE 块出现顺序排列；null = 没识别出来
     * @param images  IMAGE 块的原图（JPEG），顺序与 ocr 一致；识别不出来时嵌原图，别把图丢了
     */
    public static void write(List<KbOutline.Block> blocks, List<String> ocr,
                             List<byte[]> images, Path out) throws IOException {
        try (XWPFDocument doc = new XWPFDocument()) {
            pageSetup(doc);
            int imgIdx = 0;
            for (KbOutline.Block b : blocks) {
                if (b.kind() == KbOutline.KIND_TITLE) {
                    heading(doc, b.text(), b.level());
                } else if (b.kind() == KbOutline.KIND_SUBTITLE) {
                    // 【病因病机】【辨证论治】这类节内小标题：切片就靠它认「这一段是什么」
                    subtitle(doc, b.text());
                } else if (b.kind() == KbOutline.KIND_CAPTION) {
                    caption(doc, b.text());
                } else if (b.kind() == KbOutline.KIND_IMAGE) {
                    String md = ocr != null && imgIdx < ocr.size() ? ocr.get(imgIdx) : null;
                    byte[] raw = images != null && imgIdx < images.size() ? images.get(imgIdx) : null;
                    imgIdx++;
                    if (md != null && !md.isBlank()) {
                        body(doc, md);
                    } else if (raw != null) {
                        // 示意图（病机流程图这类）识别不出表格，但图本身是内容，得留住
                        picture(doc, raw, b.text());
                    } else {
                        note(doc, "（" + b.text() + "，内容未能取到，请对照原书核对）");
                    }
                } else if (!b.text().isBlank()) {
                    body(doc, b.text());
                }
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

    // ------------------------------------------------------------ 版式

    /** A4 纵向 + 教材常见页边距，免得打开是一片美国信纸 */
    private static void pageSetup(XWPFDocument doc) {
        try {
            CTSectPr sect = doc.getDocument().getBody().isSetSectPr()
                    ? doc.getDocument().getBody().getSectPr()
                    : doc.getDocument().getBody().addNewSectPr();
            CTPageSz sz = sect.isSetPgSz() ? sect.getPgSz() : sect.addNewPgSz();
            sz.setW(BigInteger.valueOf(11906));
            sz.setH(BigInteger.valueOf(16838));
            CTPageMar mar = sect.isSetPgMar() ? sect.getPgMar() : sect.addNewPgMar();
            mar.setLeft(BigInteger.valueOf(1474));
            mar.setRight(BigInteger.valueOf(1474));
            mar.setTop(BigInteger.valueOf(1474));
            mar.setBottom(BigInteger.valueOf(1474));
        } catch (Exception ignored) {
            // 设不上就用 Word 默认，不影响内容
        }
    }

    /**
     * 章节标题：加粗 + 按级递减字号 + 黑体。
     *
     * <p><b>为什么不设 Word 的「标题 N」样式</b>：POI 新建的空文档里样式表是空壳，
     * 自己往里塞 Heading 会得到一个没有 Normal 的 styles.xml，Word 打开是能开，
     * 但默认样式全丢。而我们的 docx 解析（{@code KbDocxOutline.levelOf}）
     * 本来就把「加粗 + 字号」当标题判据，所以肉眼看是标题、程序也认得出，够用。
     */
    private static void heading(XWPFDocument doc, String text, int level) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingBefore(level <= 2 ? 240 : 160);
        p.setSpacingAfter(120);
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setBold(true);
        r.setFontSize(level <= 1 ? 18 : level == 2 ? 15 : 13);
        eastAsia(r, "黑体");
    }

    /**
     * 节内小标题。故意比章节标题小一号、比正文粗，既区分得开，
     * 又不会让「加粗+字号」这类判据把它误当成章节级标题。
     */
    private static void subtitle(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingBefore(200);
        p.setSpacingAfter(80);
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setBold(true);
        r.setFontSize(12);
        eastAsia(r, "黑体");
    }

    /** 图题、表题：小字居中，紧跟它所说明的图或表 */
    private static void caption(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setAlignment(ParagraphAlignment.CENTER);
        p.setSpacingBefore(120);
        p.setSpacingAfter(40);
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setBold(true);
        r.setFontSize(9);
        eastAsia(r, "宋体");
    }

    /** 正文：把 markdown 里的表格变成真表格，其余按段落 */
    private static void body(XWPFDocument doc, String md) {
        String[] lines = md.split("\\r?\\n");
        List<String> tableBuf = new ArrayList<>();
        for (String line : lines) {
            String s = line.strip();
            if (MD_ROW.matcher(s).matches()) {
                tableBuf.add(s);
                continue;
            }
            if (!tableBuf.isEmpty()) {
                flushTable(doc, tableBuf);
                tableBuf.clear();
            }
            if (s.isEmpty()) {
                continue;
            }
            para(doc, s);
        }
        if (!tableBuf.isEmpty()) {
            flushTable(doc, tableBuf);
        }
    }

    private static void para(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingAfter(80);
        p.setFirstLineIndent(420);      // 首行缩进两字
        p.setAlignment(ParagraphAlignment.BOTH);
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setFontSize(11);
        eastAsia(r, "宋体");
    }

    /** 识别不出文字的图（病机流程图这类）直接嵌原图，图里的信息不能丢 */
    private static void picture(XWPFDocument doc, byte[] jpeg, String caption) {
        XWPFParagraph p = doc.createParagraph();
        p.setAlignment(ParagraphAlignment.CENTER);
        p.setSpacingBefore(120);
        p.setSpacingAfter(40);
        XWPFRun r = p.createRun();
        try {
            java.awt.image.BufferedImage bi = javax.imageio.ImageIO
                    .read(new java.io.ByteArrayInputStream(jpeg));
            int w = bi == null ? 800 : Math.max(1, bi.getWidth());
            int h = bi == null ? 400 : Math.max(1, bi.getHeight());
            // 页面可用宽度约 520px，等比缩放；POI 的长度单位是磅
            double scale = Math.min(1.0, 520.0 / w);
            r.addPicture(new java.io.ByteArrayInputStream(jpeg),
                    org.apache.poi.xwpf.usermodel.Document.PICTURE_TYPE_JPEG, "figure.jpg",
                    org.apache.poi.util.Units.toEMU(w * scale * 0.75),
                    org.apache.poi.util.Units.toEMU(h * scale * 0.75));
        } catch (Exception e) {
            r.setText("［原图插入失败］");
        }
        note(doc, caption + "（原图，图内文字未转成表格）");
    }

    private static void note(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingBefore(80);
        p.setSpacingAfter(80);
        XWPFRun r = p.createRun();
        r.setText(text);
        r.setItalic(true);
        r.setFontSize(10);
        r.setColor("808080");
        eastAsia(r, "宋体");
    }

    private static void flushTable(XWPFDocument doc, List<String> rows) {
        List<List<String>> cells = new ArrayList<>();
        List<String> head = null;
        for (String r : rows) {
            if (MD_SEP.matcher(r.replace(" ", "")).matches()
                    || MD_SEP.matcher(r).matches()) {
                continue;
            }
            List<String> c = splitRow(r);
            if (head == null) {
                head = c;
            } else {
                cells.add(c);
            }
        }
        if (head == null || head.isEmpty()) {
            return;
        }
        head = alignHead(head, cells);
        int cols = head.size();
        for (List<String> c : cells) {
            cols = Math.max(cols, c.size());
        }
        if (cells.isEmpty()) {
            // 只有表头一行，当普通段落写，不值得建表
            para(doc, String.join(" ", head));
            return;
        }
        XWPFTable t = doc.createTable(cells.size() + 1, cols);
        t.setWidth(8900);
        fill(t.getRow(0), head, cols, true);
        for (int i = 0; i < cells.size(); i++) {
            fill(t.getRow(i + 1), cells.get(i), cols, false);
        }
        // 表格后面留一点空，免得和下一段贴在一起
        XWPFParagraph gap = doc.createParagraph();
        gap.setSpacingAfter(0);
    }

    /**
     * 表头对齐：识别结果偶尔会把「(空) | 实证 | 虚证」写成「实证 | 虚证 | (空)」，
     * 少一个行名列的前导空格，整行左移一格 —— 看上去「实证」正压在「病性」头上，
     * 而下面「外邪袭肺」其实属于实证。不修的话入库文本里列归属是错的。
     *
     * <p>判据收紧到三条同时成立才动：首格有字、末格是空、至少两行数据。
     * 本来就没有行名列的两列表（表头末格有字）不会被误移。
     */
    private static List<String> alignHead(List<String> head, List<List<String>> body) {
        if (head.size() < 2 || body.isEmpty()) {
            return head;
        }
        boolean firstFilled = !head.get(0).isBlank();
        boolean lastBlank = head.get(head.size() - 1).isBlank();
        if (!firstFilled || !lastBlank) {
            return head;
        }
        // 数据行列数必须与表头一致才移。少一列说明那个末格是识别多补的，
        // 这种表本来就没有行名列，整行右移会让每列都错开
        for (List<String> b : body) {
            if (b.size() != head.size()) {
                return head;
            }
        }
        List<String> fixed = new ArrayList<>(head.size());
        fixed.add("");
        fixed.addAll(head.subList(0, head.size() - 1));
        return fixed;
    }

    private static void fill(XWPFTableRow row, List<String> values, int cols, boolean bold) {
        for (int i = 0; i < cols; i++) {
            XWPFTableCell cell = row.getCell(i);
            if (cell == null) {
                cell = row.addNewTableCell();
            }
            String v = i < values.size() ? cnPunct(values.get(i)) : "";
            // 单元格自带一个空段落，复用第一个，多的删掉
            while (cell.getParagraphs().size() > 1) {
                cell.removeParagraph(1);
            }
            XWPFParagraph p = cell.getParagraphs().isEmpty() ? cell.addParagraph() : cell.getParagraphs().get(0);
            for (int k = p.getRuns().size() - 1; k >= 0; k--) {
                p.removeRun(k);
            }
            p.setSpacingAfter(0);
            XWPFRun r = p.createRun();
            r.setText(v);
            r.setBold(bold);
            r.setFontSize(9);
            eastAsia(r, "宋体");
        }
    }

    /** 表格 OCR 回来的是半角逗号（外邪袭肺,卫表不和），中文正文里该用全角 */
    private static String cnPunct(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        boolean cjk = false;
        for (int i = 0; i < s.length(); i++) {
            if (Character.UnicodeScript.of(s.charAt(i)) == Character.UnicodeScript.HAN) {
                cjk = true;
                break;
            }
        }
        return cjk ? s.replace(',', '，').replace(';', '；') : s;
    }

    /** 拆 md 表格行：去掉首尾竖线，按未转义的竖线切 */
    private static List<String> splitRow(String row) {
        String s = row.strip();
        if (s.startsWith("|")) {
            s = s.substring(1);
        }
        if (s.endsWith("|")) {
            s = s.substring(0, s.length() - 1);
        }
        List<String> out = new ArrayList<>();
        for (String c : s.split("\\|", -1)) {
            out.add(c.strip());
        }
        return out;
    }

    /** 中文字体要单独设 eastAsia，只设 ascii 的话汉字会掉回默认字体 */
    private static void eastAsia(XWPFRun r, String font) {
        try {
            r.setFontFamily(font, XWPFRun.FontCharRange.eastAsia);
        } catch (Exception ignored) {
            // 设不上不影响文字本身
        }
    }
}
