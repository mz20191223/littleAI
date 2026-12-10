package com.aiinquiry.kb.support;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 从上传的文件里取出纯文本。
 *
 * <p>只做「取出文字」这一件事，不做版面还原、不做 OCR。扫描版 PDF 拿不到文字层是
 * 正常结果，会明确告诉用户去 OCR，而不是返回一堆空白让他以为切歪了。
 */
public final class DocumentTextExtractor {

    private DocumentTextExtractor() {
    }

    /** 支持的后缀。前端 accept 用它，后端校验也用它，只有一处定义 */
    public static final List<String> SUPPORTED = List.of(
            "txt", "md", "csv", "pdf", "doc", "docx", "xls", "xlsx");

    public static boolean supported(String ext) {
        return ext != null && SUPPORTED.contains(ext.toLowerCase());
    }

    /**
     * @throws IllegalArgumentException 格式不支持、或文件里没有文字层（扫描版）
     */
    public static String extract(Path file, String ext) throws IOException {
        String e = ext == null ? "" : ext.toLowerCase();
        return switch (e) {
            case "txt", "md", "csv" -> readPlainText(file);
            case "pdf" -> readPdf(file);
            case "docx" -> readDocx(file);
            case "doc" -> readDoc(file);
            case "xls", "xlsx" -> readWorkbook(file);
            default -> throw new IllegalArgumentException("不支持的文件格式：" + ext);
        };
    }

    // ------------------------------------------------------------ 纯文本

    /**
     * 中文 txt 有一半是 GBK 存的。先按 UTF-8 严格解码，解不开再退 GBK ——
     * 反过来（先 GBK）会把正常的 UTF-8 中文读成乱码，而且解出来不报错，最难查。
     */
    private static String readPlainText(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            return Charset.forName("GBK").decode(ByteBuffer.wrap(bytes)).toString();
        }
    }

    // ------------------------------------------------------------ PDF

    private static String readPdf(Path file) throws IOException {
        try (PDDocument doc = Loader.loadPDF(file.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);   // 双栏排版不加这句会左右串行
            String text = stripper.getText(doc);
            if (KbSplitter.count(text) < 20) {
                throw new IllegalArgumentException(
                        "这个 PDF 没有文字层（多半是扫描件），取不到正文。请先做 OCR 转成可复制的文本，或者直接传 Word / txt。");
            }
            return text;
        }
    }

    // ------------------------------------------------------------ Word

    private static String readDocx(Path file) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (InputStream in = Files.newInputStream(file);
             XWPFDocument doc = new XWPFDocument(in)) {
            List<String> lines = new ArrayList<>();
            int marked = 0;
            for (XWPFParagraph p : doc.getParagraphs()) {
                String t = p.getText();
                if (t == null || t.isBlank()) {
                    continue;
                }
                int lv = headingLevel(p);
                if (lv > 0) {
                    lines.add("#".repeat(lv) + " " + t.strip());
                    marked++;
                } else {
                    lines.add(t);
                }
            }
            // 通篇加粗的文档（整段都是 bold）标记不可信，退回纯文本，让切片器按文本形态猜
            if (marked * 5 > Math.max(1, lines.size()) * 3) {
                lines.clear();
                for (XWPFParagraph p : doc.getParagraphs()) {
                    String t = p.getText();
                    if (t != null && !t.isBlank()) {
                        lines.add(t);
                    }
                }
            }
            for (String l : lines) {
                sb.append(l).append('\n');
            }
            // 表格里的内容很多教材用它排「证型—主症」，丢了就等于漏掉半个文档
            for (XWPFTable table : doc.getTables()) {
                for (XWPFTableRow row : table.getRows()) {
                    StringBuilder line = new StringBuilder();
                    for (XWPFTableCell cell : row.getTableCells()) {
                        if (line.length() > 0) {
                            line.append('\t');
                        }
                        line.append(cell.getText().replace('\n', ' '));
                    }
                    if (!line.toString().isBlank()) {
                        sb.append(line).append('\n');
                    }
                }
            }
        }
        return sb.toString();
    }

    /**
     * 段落是不是标题、是几级。先认 Word 自己的标题样式（Heading 1/2/3、标题 1），
     * 没有样式就看「整段加粗 + 字号大于正文」。返回 0 表示正文。
     */
    private static int headingLevel(XWPFParagraph p) {
        String style = p.getStyle();
        if (style != null) {
            String s = style.trim().toLowerCase();
            if (s.contains("heading") || s.contains("标题")) {
                for (int i = 1; i <= 3; i++) {
                    if (s.contains(String.valueOf(i))) {
                        return i;
                    }
                }
                return 2;
            }
        }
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
        return 3;
    }

    private static String readDoc(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file);
             HWPFDocument doc = new HWPFDocument(in);
             WordExtractor ex = new WordExtractor(doc)) {
            return ex.getText();
        }
    }

    // ------------------------------------------------------------ Excel

    private static String readWorkbook(Path file) throws IOException {
        StringBuilder sb = new StringBuilder();
        DataFormatter fmt = new DataFormatter();
        try (InputStream in = Files.newInputStream(file);
             Workbook wb = WorkbookFactory.create(in)) {
            for (int s = 0; s < wb.getNumberOfSheets(); s++) {
                Sheet sheet = wb.getSheetAt(s);
                sb.append("【").append(sheet.getSheetName()).append("】\n");
                for (Row row : sheet) {
                    StringBuilder line = new StringBuilder();
                    short last = row.getLastCellNum();
                    for (int c = 0; c < last; c++) {
                        Cell cell = row.getCell(c);
                        String v = cell == null ? "" : fmt.formatCellValue(cell);
                        if (line.length() > 0) {
                            line.append('\t');
                        }
                        line.append(v);
                    }
                    if (!line.toString().isBlank()) {
                        sb.append(line).append('\n');
                    }
                }
                sb.append('\n');
            }
        }
        return sb.toString();
    }
}
