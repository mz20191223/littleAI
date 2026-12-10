package com.aiinquiry.kb.support;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 从上传文件里取出「和拆分子文档同一套」的正文。
 *
 * <p><b>为什么要有这个类</b>：切片入口原来自己走 {@link DocumentTextExtractor} 取纯文字流，
 * 拆分入口走 {@link KbPdfOutline}/{@link KbDocxOutline} 取块结构 —— 同一份 PDF 从两个入口
 * 进来，表格一个成行成列、一个糊成一串。两套解析必然越走越偏，所以收敛成一份：
 * 只要文件是 pdf / docx，一律先取块、把表格图 OCR 回 markdown，再拼成正文。
 *
 * <p><b>为什么拼成文本而不是直接给块</b>：切片器 {@link KbSplitter} 是按行读的，
 * 给它一段带 markdown 表格的文本，它不用改一行代码就能把表格当成普通段落切；
 * 真要改成「按块切」，等于把已经跑通的切片规则推倒重来。
 *
 * <p>docx 不 OCR：Word 里的表格是真表格，{@link KbDocxOutline#readBlocks} 直接读出来就是
 * markdown，多一次模型调用纯属浪费。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KbStructuredText {

    /** 一本教材整书的图可能有上百张，同步接口撑不住；超出的先留占位，让整本书走拆分管理 */
    private static final int MAX_OCR_IMAGES = 30;

    private static final int OCR_THREADS = 4;

    private static final int OCR_MAX_SIDE = 1800;

    /** 没识别出内容时留一句占位：宁可让人看见「这里缺一张表」，也不要静默吞掉 */
    private static final String IMAGE_PLACEHOLDER = "【此处原书为图表】";

    private final KbOcrClient ocr;

    private final ExecutorService pool = Executors.newFixedThreadPool(OCR_THREADS, r -> {
        Thread t = new Thread(r, "kb-src-ocr");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    void shutdown() {
        pool.shutdownNow();
    }

    /**
     * @param warns 解析过程中的提醒（图太多没全识别、没配密钥等），由调用方并进预览警告
     */
    public String extract(Path file, String ext, List<String> warns) throws IOException {
        if ("pdf".equalsIgnoreCase(ext)) {
            return fromPdf(file, warns);
        }
        if ("docx".equalsIgnoreCase(ext)) {
            return render(KbDocxOutline.readBlocks(file), Map.of());
        }
        // txt / md / csv / xls / xlsx 本来就没有结构可丢，继续用原来的取文方式
        return DocumentTextExtractor.extract(file, ext);
    }

    // ---------------------------------------------------------------- pdf

    private String fromPdf(Path file, List<String> warns) throws IOException {
        KbPdfOutline.Assembled assembled =
                KbPdfOutline.assembleWithPics(KbPdfOutline.read(file), KbPdfOutline.BY_BOOKMARK);
        List<KbOutline.Block> blocks = assembled.blocks();
        List<KbPdfOutline.Pic> pics = assembled.pics();

        int total = 0;
        for (KbOutline.Block b : blocks) {
            if (b.kind() == KbOutline.KIND_IMAGE) {
                total++;
            }
        }

        Map<Integer, String> ocrText = new HashMap<>();
        if (total == 0) {
            return render(blocks, ocrText);
        }
        if (!ocr.configured()) {
            warns.add("没配模型密钥，PDF 里的 " + total + " 张图表无法还原成表格，正文里只留了占位");
            return render(blocks, ocrText);
        }

        int limit = Math.min(total, MAX_OCR_IMAGES);
        if (total > limit) {
            warns.add("这份 PDF 有 " + total + " 张图，本次只识别前 " + limit + " 张；整本书请用「拆分管理」");
        }

        Map<Integer, byte[]> jpegs = new LinkedHashMap<>();
        try (PDDocument pdf = Loader.loadPDF(file.toFile())) {
            for (int i = 0; i < limit; i++) {
                KbPdfOutline.Pic p = pics.get(i);
                try {
                    PDImageXObject img = KbPdfOutline.imageAt(pdf, p.page(), p.ordinal());
                    byte[] bytes = img == null ? null : toJpeg(img);
                    if (bytes != null) {
                        jpegs.put(i, bytes);
                    }
                } catch (Exception e) {
                    // 单张取不出来就当没有，位置留占位，不影响其它图
                    log.debug("第 {} 张图取不出来：{}", i, e.getMessage());
                }
            }
        }
        recognize(jpegs, ocrText);
        return render(blocks, ocrText);
    }

    private void recognize(Map<Integer, byte[]> jpegs, Map<Integer, String> out) {
        if (jpegs.isEmpty()) {
            return;
        }
        List<Future<?>> tasks = new ArrayList<>();
        for (Map.Entry<Integer, byte[]> e : jpegs.entrySet()) {
            tasks.add(pool.submit(() -> {
                try {
                    String md = ocr.recognize(e.getValue());
                    if (md != null && !md.isBlank()) {
                        out.put(e.getKey(), md);
                    }
                } catch (Throwable t) {
                    log.warn("图片识别失败：{} {}", t.getClass().getSimpleName(), t.getMessage());
                }
            }));
        }
        for (Future<?> f : tasks) {
            try {
                f.get();
            } catch (Exception e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                log.warn("识别任务异常：{} {}", cause.getClass().getSimpleName(), cause.getMessage());
            }
        }
    }

    // ---------------------------------------------------------------- 渲染

    /**
     * 块 → 正文。图按「第几个 IMAGE」取对应那张的识别结果，顺序不能乱：
     * {@link KbPdfOutline#assembleWithPics} 保证 pics 的顺序严格等于块里 IMAGE 出现的顺序。
     */
    private String render(List<KbOutline.Block> blocks, Map<Integer, String> ocrText) {
        StringBuilder sb = new StringBuilder();
        int at = 0;
        for (KbOutline.Block b : blocks) {
            if (b.kind() == KbOutline.KIND_IMAGE) {
                String md = ocrText.get(at++);
                sb.append(md == null || md.isBlank() ? IMAGE_PLACEHOLDER : md.strip()).append("\n\n");
                continue;
            }
            String t = b.text();
            if (t == null || t.isBlank()) {
                continue;
            }
            sb.append(t).append("\n\n");
        }
        return sb.toString().strip();
    }

    private byte[] toJpeg(PDImageXObject img) throws IOException {
        BufferedImage src = img.getImage();
        if (src == null) {
            return null;
        }
        int w = src.getWidth();
        int h = src.getHeight();
        double scale = Math.min(1.0, (double) OCR_MAX_SIDE / Math.max(w, h));
        BufferedImage dst = src;
        if (scale < 1.0) {
            int nw = Math.max(1, (int) Math.round(w * scale));
            int nh = Math.max(1, (int) Math.round(h * scale));
            dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = dst.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, nw, nh, null);
            g.dispose();
        } else if (dst.getType() != BufferedImage.TYPE_INT_RGB) {
            BufferedImage rgb = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            g.drawImage(src, 0, 0, null);
            g.dispose();
            dst = rgb;
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(dst, "jpg", bos);
        return bos.toByteArray();
    }
}
