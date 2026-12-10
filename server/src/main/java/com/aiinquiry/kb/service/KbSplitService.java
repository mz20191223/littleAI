package com.aiinquiry.kb.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.common.PageVO;
import com.aiinquiry.common.auth.AdminContext;
import com.aiinquiry.kb.dto.KbSplitConfirmRequest;
import com.aiinquiry.kb.dto.KbSplitDocVO;
import com.aiinquiry.kb.dto.KbSplitJobVO;
import com.aiinquiry.kb.entity.KbSplitDoc;
import com.aiinquiry.kb.entity.KbSplitJob;
import com.aiinquiry.kb.mapper.KbSplitDocMapper;
import com.aiinquiry.kb.mapper.KbSplitJobMapper;
import com.aiinquiry.kb.support.DocumentTextExtractor;
import com.aiinquiry.kb.support.KbDocxOutline;
import com.aiinquiry.kb.support.KbOcrClient;
import com.aiinquiry.kb.support.KbOutline;
import com.aiinquiry.kb.support.KbPdfDocWriter;
import com.aiinquiry.kb.support.KbPdfOutline;
import com.aiinquiry.kb.support.KbSplitPlanner;
import com.aiinquiry.kb.support.KbSplitStrategy;
import com.aiinquiry.kb.support.KbSplitter;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 拆分管理：一本教材进来，先按标题层级算出「会拆成几份」，人确认了才真的生成子文档。
 *
 * <p>两种输入走同一套区间逻辑（{@link KbOutline}），只是取结构的办法不同：
 * Word 读大纲级别，PDF 读书签。换任何一本教材都不需要改代码。
 *
 * <p><b>确认为什么是异步的</b>：PDF 里的证型表格是图片，图里的字不在文本层，
 * 一本 600 页的教材有一百多张，逐张识别要一两分钟。同步请求会被网关 60 秒切断，
 * 用户看到超时但后台还在跑。所以确认只做「标记 + 起任务」，页面轮询进度。
 */
@Slf4j
@Service
public class KbSplitService {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");

    /** 子文档状态 */
    public static final int DOC_CANDIDATE = 0;
    public static final int DOC_PARSED = 1;
    public static final int DOC_CHUNKED = 2;
    public static final int DOC_REVIEWED = 3;

    /** 任务状态 */
    public static final int JOB_PENDING = 0;
    public static final int JOB_DONE = 1;
    public static final int JOB_CANCELED = 2;
    public static final int JOB_FAILED = 3;
    public static final int JOB_GENERATING = 4;

    /** 小于这个字数的一份默认不勾：多半是书名、章名这种只占一行的东西 */
    private static final int MIN_USEFUL_CHARS = 60;

    /** 表格图识别不适合一次开太多，服务器只有 2 核 */
    private static final int OCR_THREADS = 4;

    /** 送识别的图最长边，太大既慢又容易触发输出失控 */
    private static final int OCR_MAX_SIDE = 1800;

    private final KbSplitJobMapper jobMapper;
    private final KbSplitDocMapper docMapper;
    private final KbOcrClient ocr;
    private final TransactionTemplate tx;
    /** 子文档重写后要让它清块缓存，否则切片仍按旧内容走 */
    private final KbSliceService sliceService;

    /** 生成任务排队跑：一次一本，避免两本书同时抢内存 */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "kb-split-gen");
        t.setDaemon(true);
        return t;
    });

    private final ExecutorService ocrPool = Executors.newFixedThreadPool(OCR_THREADS, r -> {
        Thread t = new Thread(r, "kb-split-ocr");
        t.setDaemon(true);
        return t;
    });

    /**
     * 解析结果缓存：详情页要层级统计、换切法要重算区间，PDF 重读一本五秒，没必要每次刷新都跑。
     *
     * <p>缓存的是「体检 + 所有试过的切法」，不只是当前选中的那一种 ——
     * 用户点「换成字号切法」时能立刻给出结果，不用再等五秒。
     */
    private final Map<Long, KbSplitPlanner.Plan> planCache = new ConcurrentHashMap<>();

    @Value("${kb.upload-dir:./uploads/kb}")
    private String uploadDir;

    public KbSplitService(KbSplitJobMapper jobMapper, KbSplitDocMapper docMapper,
                          KbOcrClient ocr, PlatformTransactionManager txManager,
                          KbSliceService sliceService) {
        this.jobMapper = jobMapper;
        this.docMapper = docMapper;
        this.ocr = ocr;
        this.tx = new TransactionTemplate(txManager);
        this.sliceService = sliceService;
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
        ocrPool.shutdownNow();
    }

    // ---------------------------------------------------------------- 上传解析

    /** 上传 → 解析 → 建任务 + 候选清单。不生成任何子文件。 */
    @Transactional
    public KbSplitJobVO upload(MultipartFile file, String title, Integer level) {
        if (file == null || file.isEmpty()) {
            throw BizException.badRequest("没收到文件");
        }
        String original = StringUtils.hasText(file.getOriginalFilename())
                ? file.getOriginalFilename() : "未命名";
        String ext = extOf(original);
        /*
         * 两种格式各走各的取结构办法：
         * docx 读 Word 大纲级别，pdf 读自带书签。txt / md 没有层级，拆出来会丢表格，直接拒。
         */
        if (!"docx".equals(ext) && !"pdf".equals(ext)) {
            throw BizException.badRequest("只支持 .docx 和 .pdf。"
                    + "Word 靠标题样式、PDF 靠书签目录取结构，"
                    + "txt、md 这类纯文本没有层级，拆出来会丢表格和字体");
        }

        Path saved = save(file, ext);
        int chars;
        KbSplitPlanner.Plan plan;
        try {
            plan = plan(saved, ext);
            chars = plan.signals().chars();
        } catch (Exception e) {
            deleteQuietly(saved);
            throw BizException.badRequest("文件读不出来：" + safeMsg(e) + "。确认文件没有加密或损坏");
        }
        if (chars == 0) {
            deleteQuietly(saved);
            throw BizException.badRequest("这个文件里没有可读取的文字。"
                    + "如果是拍照或扫描的书，需要先做一遍文字识别再上传");
        }
        KbSplitPlanner.Candidate pick = plan.picked();
        if (pick == null) {
            deleteQuietly(saved);
            throw BizException.badRequest("这份文档找不到可用的拆分依据：" + reasons(plan));
        }
        int lv = pickLevel(pick, level);
        List<KbOutline.Section> sections = KbSplitPlanner.sectionsAt(pick, lv);

        KbSplitJob job = new KbSplitJob();
        job.setTitle(StringUtils.hasText(title) ? title.trim() : stripExt(original));
        job.setFileName(original);
        job.setFilePath(saved.toString());
        job.setFileSize(file.getSize());
        job.setFileExt(ext);
        job.setCharCount(chars);
        job.setLevelCount(pick.outline().maxLevel());
        job.setStrategy(pick.code());
        job.setPickedLevel(lv);
        job.setCandidateCount(sections.size());
        job.setDocCount(0);
        job.setStatus(JOB_PENDING);
        job.setUploader(AdminContext.displayName());
        job.setUploaderId(AdminContext.userId());
        jobMapper.insert(job);

        saveCandidates(job.getId(), sections);
        remember(job.getId(), plan);
        return detail(job.getId());
    }

    /**
     * 换一种切法：书签 / 字号 / 编号 各点一遍，看谁切得像。
     *
     * <p>候选清单整批重建，因此只允许在确认前用 —— 改名、合并这些手工调整会丢。
     */
    @Transactional
    public KbSplitJobVO changeStrategy(Long id, String code, Integer level) {
        KbSplitJob job = require(id);
        if (job.getStatus() != JOB_PENDING) {
            throw BizException.badRequest("这条任务已经处理过了，不能再换切法");
        }
        if (!StringUtils.hasText(code)) {
            throw BizException.badRequest("没指定用哪种切法");
        }
        KbSplitPlanner.Plan plan = planOf(job);
        KbSplitPlanner.Candidate c = plan.byCode(code);
        if (c == null) {
            throw BizException.badRequest("没有叫「" + code + "」的切法");
        }
        if (!c.available()) {
            throw BizException.badRequest(c.reason());
        }
        return applyCandidate(job, c, level);
    }

    /**
     * 换一层标题重扫：同一种切法里换深浅。
     *
     * <p>只重建候选清单，切法本身不变。
     */
    @Transactional
    public KbSplitJobVO changeLevel(Long id, Integer level) {
        if (level == null || level < 1) {
            throw BizException.badRequest("层数不对，从 1 开始");
        }
        KbSplitJob job = require(id);
        if (job.getStatus() != JOB_PENDING) {
            throw BizException.badRequest("这条任务已经处理过了，不能再换层级");
        }
        KbSplitPlanner.Plan plan = planOf(job);
        KbSplitPlanner.Candidate c = plan.byCode(job.getStrategy());
        if (c == null || !c.available()) {
            c = plan.picked();
        }
        if (c == null) {
            throw BizException.badRequest("这份文档找不到可用的拆分依据：" + reasons(plan));
        }
        return applyCandidate(job, c, level);
    }

    /** 把某条切法的某一层落成候选清单，并把任务上的记录改过来 */
    private KbSplitJobVO applyCandidate(KbSplitJob job, KbSplitPlanner.Candidate c, Integer level) {
        int lv = pickLevel(c, level);
        List<KbOutline.Section> sections = KbSplitPlanner.sectionsAt(c, lv);

        docMapper.delete(new LambdaQueryWrapper<KbSplitDoc>().eq(KbSplitDoc::getJobId, job.getId()));
        saveCandidates(job.getId(), sections);

        job.setStrategy(c.code());
        job.setPickedLevel(lv);
        job.setLevelCount(c.outline().maxLevel());
        job.setCandidateCount(sections.size());
        touch(job);
        jobMapper.updateById(job);
        return detail(job.getId());
    }

    /**
     * 确认拆分：先把勾选结果落库、任务置「生成中」，再交给后台生成。
     * 返回时文件还没写出来，页面按 {@code status=4} 轮询。
     */
    public KbSplitJobVO confirm(Long id, KbSplitConfirmRequest req) {
        KbSplitJob job = require(id);
        if (job.getStatus() == JOB_GENERATING) {
            throw BizException.badRequest("这条正在生成，别重复点");
        }
        if (job.getStatus() == JOB_DONE) {
            throw BizException.badRequest("这条任务已经确认过了");
        }
        if (job.getStatus() != JOB_PENDING) {
            throw BizException.badRequest("这条任务状态不允许确认");
        }
        List<KbSplitConfirmRequest.Item> picked = req == null ? null : req.getDocs();
        if (picked == null || picked.isEmpty()) {
            throw BizException.badRequest("一份都没勾选，确认不了。要么勾上几份，要么直接作废这条任务");
        }

        tx.executeWithoutResult(status -> markPicked(job, picked));
        planCache.remove(id);
        worker.submit(() -> generate(id));
        return detail(id);
    }

    /** 生成失败后按原来的清单重跑，不用重新上传、重新勾选 */
    public KbSplitJobVO retry(Long id) {        KbSplitJob job = require(id);
        if (job.getStatus() == JOB_GENERATING) {
            throw BizException.badRequest("这条正在生成，别重复点");
        }
        if (job.getStatus() != JOB_FAILED) {
            throw BizException.badRequest("只有生成失败的任务能重试");
        }
        job.setStatus(JOB_GENERATING);
        job.setFailReason(null);
        job.setProgress("准备中");
        touch(job);
        jobMapper.updateById(job);
        worker.submit(() -> generate(id));
        return detail(id);
    }

    /**
     * 只重跑一份子文档。
     *
     * <p>改了「取结构」或「表格识别」的规则之后，整本书 79 份重跑一遍要十几分钟，
     * 而问题往往只出在几份上。有了这个入口，改完拿一份验证，对了再整体重跑。
     */
    public void regenerateDoc(Long docId) {
        KbSplitDoc doc = docId == null ? null : docMapper.selectById(docId);
        if (doc == null) {
            throw BizException.badRequest("这份子文档不存在");
        }
        KbSplitJob job = require(doc.getJobId());
        if (!"pdf".equals(job.getFileExt())) {
            throw BizException.badRequest("只有 PDF 拆出来的子文档能单独重生成");
        }
        try {
            Path src = Paths.get(job.getFilePath());
            if (!Files.exists(src)) {
                throw new IOException("原文件不在了（可能被清理），请删除这条重新上传");
            }
            Path outDir = Paths.get(uploadDir, "split", String.valueOf(job.getId()));
            Files.createDirectories(outDir);
            generateFromPdf(job, src, outDir, List.of(doc));
            sliceService.evict(doc.getId());
            progress(job.getId(), null);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("重生成失败：" + safeMsg(e));
        }
    }

    /** 作废：还没确认就放弃。已确认的不能作废，得先把子文档处理掉 */
    @Transactional
    public void cancel(Long id) {
        KbSplitJob job = require(id);
        if (job.getStatus() == JOB_DONE || job.getStatus() == JOB_GENERATING) {
            throw BizException.badRequest("这条已经拆出子文档了，不能作废");
        }
        docMapper.delete(new LambdaQueryWrapper<KbSplitDoc>().eq(KbSplitDoc::getJobId, id));
        planCache.remove(id);
        job.setStatus(JOB_CANCELED);
        job.setDocCount(0);
        touch(job);
        jobMapper.updateById(job);
    }

    /**
     * 把某一份并进它前面那一份。
     *
     * <p>自动切分再准也会有几处切得不合意 —— 最常见的是「章概述」被切成一份两页纸的东西、
     * 或者某个病下的【文献推介】想留在同一份里。让清单能就地改，比重新上传一遍省事得多，
     * 也把「格式不规整、切不准」从灾难降级成改一刀。
     *
     * <p>只动区间终点和字数，不动块下标：合并后的那份从上一份的开头一直盖到这一份的结尾。
     */
    @Transactional
    public KbSplitJobVO mergeUp(Long jobId, Long docId) {
        KbSplitJob job = require(jobId);
        if (job.getStatus() != JOB_PENDING) {
            throw BizException.badRequest("只有待确认的任务能调整清单");
        }
        List<KbSplitDoc> docs = docsOf(jobId);
        int at = -1;
        for (int i = 0; i < docs.size(); i++) {
            if (docs.get(i).getId().equals(docId)) {
                at = i;
                break;
            }
        }
        if (at < 0) {
            throw BizException.badRequest("这一份已经不在清单里了，刷新页面再看看");
        }
        if (at == 0) {
            throw BizException.badRequest("这是第一份，前面没有可以并进去的");
        }
        KbSplitDoc cur = docs.get(at);
        KbSplitDoc prev = docs.get(at - 1);

        prev.setBlockEnd(nz(cur.getBlockEnd()));
        prev.setCharCount(nz(prev.getCharCount()) + nz(cur.getCharCount()));
        prev.setChildCount(nz(prev.getChildCount()) + 1 + nz(cur.getChildCount()));
        String pv = (prev.getPreview() == null ? "" : prev.getPreview())
                + "\n" + (cur.getPreview() == null ? "" : cur.getPreview());
        prev.setPreview(cut(pv, 700));
        docMapper.updateById(prev);
        docMapper.deleteById(cur.getId());

        List<KbSplitDoc> rest = docsOf(jobId);
        int seq = 1;
        for (KbSplitDoc d : rest) {
            if (!Integer.valueOf(seq).equals(d.getSeq())) {
                d.setSeq(seq);
                docMapper.updateById(d);
            }
            seq++;
        }
        job.setCandidateCount(rest.size());
        touch(job);
        jobMapper.updateById(job);
        return detail(jobId);
    }

    @Transactional
    public void delete(Long id) {
        KbSplitJob job = require(id);
        if (job.getStatus() == JOB_GENERATING) {
            throw BizException.badRequest("这条正在生成，等它跑完再删");
        }
        docMapper.delete(new LambdaQueryWrapper<KbSplitDoc>().eq(KbSplitDoc::getJobId, id));
        jobMapper.deleteById(id);
        planCache.remove(id);
        if (StringUtils.hasText(job.getFilePath())) {
            deleteQuietly(Paths.get(job.getFilePath()));
        }
        deleteDir(Paths.get(uploadDir, "split", String.valueOf(id)));
    }

    // ---------------------------------------------------------------- 生成（后台线程）

    private void generate(Long jobId) {
        KbSplitJob job = jobMapper.selectById(jobId);
        if (job == null) {
            return;
        }
        try {
            Path src = Paths.get(job.getFilePath());
            if (!Files.exists(src)) {
                throw new IOException("原文件不在了（可能被清理），请删除这条重新上传");
            }
            Path outDir = Paths.get(uploadDir, "split", String.valueOf(jobId));
            Files.createDirectories(outDir);

            List<KbSplitDoc> docs = docMapper.selectList(new LambdaQueryWrapper<KbSplitDoc>()
                    .eq(KbSplitDoc::getJobId, jobId)
                    .eq(KbSplitDoc::getStatus, DOC_PARSED)
                    .orderByAsc(KbSplitDoc::getSeq));
            if (docs.isEmpty()) {
                throw new IOException("没有待生成的子文档，刷新后重新确认");
            }

            if ("pdf".equals(job.getFileExt())) {
                generateFromPdf(job, src, outDir, docs);
            } else {
                generateFromDocx(job, src, outDir, docs);
            }

            jobMapper.update(null, new LambdaUpdateWrapper<KbSplitJob>()
                    .eq(KbSplitJob::getId, jobId)
                    .set(KbSplitJob::getStatus, JOB_DONE)
                    .set(KbSplitJob::getProgress, null)
                    .set(KbSplitJob::getFailReason, null)
                    .set(KbSplitJob::getDocCount, docs.size()));
            // 文件都是同名覆盖，不复用旧块缓存
            for (KbSplitDoc d : docs) {
                sliceService.evict(d.getId());
            }
        } catch (Exception e) {
            jobMapper.update(null, new LambdaUpdateWrapper<KbSplitJob>()
                    .eq(KbSplitJob::getId, jobId)
                    .set(KbSplitJob::getStatus, JOB_FAILED)
                    .set(KbSplitJob::getProgress, null)
                    .set(KbSplitJob::getFailReason, cut(safeMsg(e), 480)));
        }
    }

    /** Word：原件只解析一次，按区间拼 document.xml，格式原样带过来 */
    private void generateFromDocx(KbSplitJob job, Path src, Path outDir, List<KbSplitDoc> docs)
            throws IOException {
        progress(job.getId(), "正在生成 " + docs.size() + " 份子文档");
        List<int[]> ranges = new ArrayList<>();
        List<Path> outs = new ArrayList<>();
        for (KbSplitDoc d : docs) {
            outs.add(outDir.resolve(fileNameOf(d)));
            ranges.add(new int[]{nz(d.getBlockStart()), nz(d.getBlockEnd())});
        }
        KbDocxOutline.writeSections(src, ranges, outs);
        for (int i = 0; i < docs.size(); i++) {
            docs.get(i).setFilePath(outs.get(i).toString());
            docMapper.updateById(docs.get(i));
        }
    }

    /**
     * PDF：先把选中那几份里的图识别成文字，再逐份写 docx。
     *
     * <p>只处理「这次勾选的份里出现过的图」：只勾三份却把全书一百多张都识别一遍，
     * 既费钱又费时，还会让进度条看起来毫无进展。
     */
    private void generateFromPdf(KbSplitJob job, Path src, Path outDir, List<KbSplitDoc> docs)
            throws IOException {
        // 按任务记的切法重算一遍块，保证「预览看到的」和「生成出来的」是同一套区间
        KbPdfOutline.Doc parsed = KbPdfOutline.read(src);
        // 图片顺序必须跟着块里 IMAGE 出现的顺序走，不能直接用 parsed.pics()：
        // 跨页表格的图会被挪到图题下面，两者顺序不再一致
        KbPdfOutline.Assembled assembled = KbPdfOutline.assembleWithPics(parsed, pdfSource(job.getStrategy()));
        List<KbOutline.Block> blocks = assembled.blocks();
        List<KbPdfOutline.Pic> pics = assembled.pics();

        List<int[]> ranges = new ArrayList<>();
        Set<Integer> needIdx = new java.util.TreeSet<>();
        for (KbSplitDoc d : docs) {
            int start = clamp(nz(d.getBlockStart()), blocks.size());
            int end = Math.max(start, clamp(nz(d.getBlockEnd()), blocks.size()));
            ranges.add(new int[]{start, end});
            int imgAt = imageIndexBefore(blocks, start);
            for (int i = start; i < end; i++) {
                if (blocks.get(i).kind() == KbOutline.KIND_IMAGE) {
                    needIdx.add(imgAt++);
                }
            }
        }

        // 先把图抽成 JPEG：PDFBox 的文档对象不能多线程同时读，抽完再并发上传
        Map<Integer, byte[]> jpegs = new LinkedHashMap<>();
        if (!needIdx.isEmpty()) {
            try (PDDocument doc = Loader.loadPDF(src.toFile())) {
                for (int idx : needIdx) {
                    KbPdfOutline.Pic p = pics.get(idx);
                    try {
                        PDImageXObject img = KbPdfOutline.imageAt(doc, p.page(), p.ordinal());
                        byte[] bytes = img == null ? null : toJpeg(img);
                        if (bytes != null) {
                            jpegs.put(idx, bytes);
                        }
                    } catch (Exception ignored) {
                        // 单张取不出来就当没有，生成时留占位说明
                    }
                }
            }
        }

        Map<Integer, String> recognized = new ConcurrentHashMap<>();
        if (!jpegs.isEmpty()) {
            if (ocr.configured()) {
                progress(job.getId(), "正在识别表格 0/" + jpegs.size());
                recognizeAll(jpegs, recognized, job.getId());
            } else {
                progress(job.getId(), "没配模型密钥，图片保留原图");
            }
        }

        int done = 0;
        for (int k = 0; k < docs.size(); k++) {
            KbSplitDoc d = docs.get(k);
            int start = ranges.get(k)[0];
            int end = ranges.get(k)[1];
            List<KbOutline.Block> slice = blocks.subList(start, end);

            int imgAt = imageIndexBefore(blocks, start);
            List<String> ocrOfDoc = new ArrayList<>();
            List<byte[]> imgOfDoc = new ArrayList<>();
            for (KbOutline.Block b : slice) {
                if (b.kind() == KbOutline.KIND_IMAGE) {
                    ocrOfDoc.add(tableOnly(recognized.get(imgAt)));
                    imgOfDoc.add(jpegs.get(imgAt));
                    imgAt++;
                }
            }

            Path out = outDir.resolve(fileNameOf(d));
            KbPdfDocWriter.write(slice, ocrOfDoc, imgOfDoc, out);
            d.setFilePath(out.toString());
            docMapper.updateById(d);
            done++;
            progress(job.getId(), "正在生成子文档 " + done + "/" + docs.size());
        }
    }

    /**
     * 识别结果里没有表格就丢掉。
     *
     * <p>做识别是为了把表格截图还原成能检索的结构；一张流程图、示意图识别出来
     * 往往是一堆顺序错乱的词，用它顶掉原图反而更糟 —— 实测「头痛」那份的病因病机
     * 演变图就是这么变成一堆乱字的（子文档里表格 0、图 0）。
     *
     * <p>判据只看「出来的东西里有没有一张 markdown 表格」，没有就退回原图。
     * 宁可留一张图，也不要一段读不通的文字。
     */
    private String tableOnly(String md) {
        if (md == null || md.isBlank()) {
            return null;
        }
        for (String line : md.split("\n")) {
            String t = line.strip();
            if (t.startsWith("|") && t.contains("---")) {
                return md;
            }
        }
        return null;
    }

    /** 全书第几张图：前面有几个 IMAGE 块，就是第几张 */
    private int imageIndexBefore(List<KbOutline.Block> blocks, int start) {
        int n = 0;
        for (int i = 0; i < start && i < blocks.size(); i++) {
            if (blocks.get(i).kind() == KbOutline.KIND_IMAGE) {
                n++;
            }
        }
        return n;
    }

    private int clamp(int v, int max) {
        return Math.max(0, Math.min(v, max));
    }

    /** 任务记的切法 → 组装块用的边界来源。没记过（老数据）按书签 */
    private String pdfSource(String strategy) {
        if (KbSplitPlanner.FONT.equals(strategy)) {
            return KbPdfOutline.BY_FONT;
        }
        if (KbSplitPlanner.NUMBERING.equals(strategy)) {
            return KbPdfOutline.BY_NUMBERING;
        }
        return KbPdfOutline.BY_BOOKMARK;
    }

    /** 并发识别。成功的进结果表，失败的不进 —— 生成时那段会用原图顶上 */
    private void recognizeAll(Map<Integer, byte[]> jpegs, Map<Integer, String> out, Long jobId) {
        AtomicInteger finished = new AtomicInteger();
        int total = jpegs.size();
        List<Future<?>> tasks = new ArrayList<>();
        for (Map.Entry<Integer, byte[]> e : jpegs.entrySet()) {
            final int idx = e.getKey();
            final byte[] bytes = e.getValue();
            tasks.add(ocrPool.submit(() -> {
                try {
                    String md = ocr.recognize(bytes);
                    if (md != null && !md.isBlank()) {
                        out.put(idx, md);
                    }
                } catch (Throwable t) {
                    // 线程池里抛什么都得留痕，否则「一张都没识别出来」查不出原因
                    log.warn("第 {} 张图识别异常：{} {}", idx, t.getClass().getSimpleName(), t.getMessage());
                } finally {
                    int n = finished.incrementAndGet();
                    if (n % 5 == 0 || n == total) {
                        progress(jobId, "正在识别表格 " + n + "/" + total);
                    }
                }
            }));
        }
        for (Future<?> f : tasks) {
            try {
                f.get();
            } catch (Exception e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                log.warn("识别任务失败：{} {}", cause.getClass().getSimpleName(), cause.getMessage());
            }
        }
    }

    /**
     * 转 JPEG 并缩到识别够用的尺寸。
     *
     * <p>必须转：实测同一张 PNG 传给识别接口会静默返回空结果，
     * 换成 JPEG 立刻正常，而且两次结果逐字一致 —— 不是图片内容的问题。
     */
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

    // ---------------------------------------------------------------- 查

    /**
     * 列表。筛选口径按「管理人找得到这件事」来设计：
     * 人员一个框匹配上传人 / 确认人 / 更新人，时间范围配一个「按哪个时间筛」。
     */
    public PageVO<KbSplitJobVO> list(String keyword, Integer status, String operator,
                                     String dateFrom, String dateTo, String timeField,
                                     Integer page, Integer size) {
        LambdaQueryWrapper<KbSplitJob> q = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            q.and(w -> w.like(KbSplitJob::getTitle, kw)
                    .or().like(KbSplitJob::getFileName, kw)
                    .or().like(KbSplitJob::getUploader, kw));
        }
        if (status != null) {
            q.eq(KbSplitJob::getStatus, status);
        }
        if (StringUtils.hasText(operator)) {
            String op = operator.trim();
            q.and(w -> w.eq(KbSplitJob::getUploader, op)
                    .or().eq(KbSplitJob::getConfirmedBy, op)
                    .or().eq(KbSplitJob::getUpdatedBy, op));
        }
        LocalDateTime from = parseStart(dateFrom);
        LocalDateTime to = parseEnd(dateTo);
        String field = StringUtils.hasText(timeField) ? timeField : "created";
        if (from != null || to != null) {
            switch (field) {
                case "confirmed" -> {
                    if (from != null) {
                        q.ge(KbSplitJob::getConfirmedAt, from);
                    }
                    if (to != null) {
                        q.le(KbSplitJob::getConfirmedAt, to);
                    }
                }
                case "updated" -> {
                    if (from != null) {
                        q.ge(KbSplitJob::getUpdatedAt, from);
                    }
                    if (to != null) {
                        q.le(KbSplitJob::getUpdatedAt, to);
                    }
                }
                default -> {
                    if (from != null) {
                        q.ge(KbSplitJob::getCreatedAt, from);
                    }
                    if (to != null) {
                        q.le(KbSplitJob::getCreatedAt, to);
                    }
                }
            }
        }
        q.orderByDesc(KbSplitJob::getId);

        long total;
        List<KbSplitJob> rows;
        if (size != null && size > 0) {
            total = jobMapper.selectCount(q);
            rows = total == 0 ? List.of() : jobMapper.selectList(q.last(PageVO.limit(page, size)));
        } else {
            rows = jobMapper.selectList(q);
            total = rows.size();
        }
        List<KbSplitJobVO> vos = new ArrayList<>(rows.size());
        for (KbSplitJob j : rows) {
            vos.add(toVO(j, false));
        }
        return PageVO.of(total, vos);
    }

    public KbSplitJobVO detail(Long id) {
        return toVO(require(id), true);
    }

    /** 人员下拉：把三个人员列去重后给前端，省得前端再拼 */
    public List<String> operators() {
        Set<String> names = new LinkedHashSet<>();
        for (KbSplitJob j : jobMapper.selectList(null)) {
            if (StringUtils.hasText(j.getUploader())) {
                names.add(j.getUploader());
            }
            if (StringUtils.hasText(j.getConfirmedBy())) {
                names.add(j.getConfirmedBy());
            }
            if (StringUtils.hasText(j.getUpdatedBy())) {
                names.add(j.getUpdatedBy());
            }
        }
        return new ArrayList<>(names);
    }

    // ---------------------------------------------------------------- 内部

    /** 勾选结果落库：改名字、定顺序、删掉没勾的，任务置生成中 */
    private void markPicked(KbSplitJob job, List<KbSplitConfirmRequest.Item> picked) {
        List<KbSplitDoc> candidates = docsOf(job.getId());
        Map<Long, KbSplitDoc> byId = new LinkedHashMap<>();
        for (KbSplitDoc d : candidates) {
            byId.put(d.getId(), d);
        }
        Set<Long> keepIds = new HashSet<>();
        int seq = 1;
        for (KbSplitConfirmRequest.Item it : picked) {
            if (it == null || it.getId() == null) {
                continue;
            }
            KbSplitDoc d = byId.get(it.getId());
            if (d == null) {
                throw BizException.badRequest("有一份子文档已经不存在了，刷新页面重新确认");
            }
            String name = StringUtils.hasText(it.getTitle()) ? it.getTitle().trim() : d.getTitle();
            if (!StringUtils.hasText(name)) {
                name = "第" + seq + "份";
            }
            d.setTitle(name);
            d.setSeq(seq);
            d.setStatus(DOC_PARSED);
            docMapper.updateById(d);
            keepIds.add(d.getId());
            seq++;
        }
        // 没勾的那些是预览用的候选，确认后就没意义了
        for (KbSplitDoc d : candidates) {
            if (!keepIds.contains(d.getId())) {
                docMapper.deleteById(d.getId());
            }
        }

        job.setStatus(JOB_GENERATING);
        job.setProgress("准备中");
        job.setCandidateCount(keepIds.size());
        job.setDocCount(0);
        job.setConfirmedBy(AdminContext.displayName());
        job.setConfirmedById(AdminContext.userId());
        job.setConfirmedAt(LocalDateTime.now());
        job.setUpdatedBy(AdminContext.displayName());
        job.setUpdatedById(AdminContext.userId());
        job.setFailReason(null);
        jobMapper.updateById(job);
    }

    private void progress(Long jobId, String text) {
        jobMapper.update(null, new LambdaUpdateWrapper<KbSplitJob>()
                .eq(KbSplitJob::getId, jobId)
                .set(KbSplitJob::getProgress, text));
    }

    private void saveCandidates(Long jobId, List<KbOutline.Section> sections) {
        for (KbOutline.Section s : sections) {
            KbSplitDoc d = new KbSplitDoc();
            d.setJobId(jobId);
            d.setSeq(s.seq());
            d.setTitle(s.title());
            d.setOriginTitle(s.title());
            d.setPath(s.path());
            d.setLevel(s.level());
            d.setCharCount(s.chars());
            d.setChildCount(s.childCount());
            d.setPreview(s.preview());
            d.setBlockStart(s.start());
            d.setBlockEnd(s.end());
            d.setStatus(DOC_CANDIDATE);
            d.setChunkCount(0);
            docMapper.insert(d);
        }
    }

    private List<KbSplitDoc> docsOf(Long jobId) {
        return docMapper.selectList(new LambdaQueryWrapper<KbSplitDoc>()
                .eq(KbSplitDoc::getJobId, jobId)
                .orderByAsc(KbSplitDoc::getSeq)
                .orderByAsc(KbSplitDoc::getId));
    }

    private KbSplitJob require(Long id) {
        KbSplitJob job = id == null ? null : jobMapper.selectById(id);
        if (job == null) {
            throw BizException.badRequest("拆分任务不存在");
        }
        return job;
    }

    /** 记一下谁改的，列表要显示「更新人 / 更新时间」 */
    private void touch(KbSplitJob job) {
        job.setUpdatedBy(AdminContext.displayName());
        job.setUpdatedById(AdminContext.userId());
    }

    private KbSplitJobVO toVO(KbSplitJob j, boolean withDocs) {
        KbSplitJobVO v = new KbSplitJobVO();
        v.setId(j.getId());
        v.setTitle(j.getTitle());
        v.setFileName(j.getFileName());
        v.setFileSize(j.getFileSize());
        v.setFileExt(j.getFileExt());
        v.setCharCount(j.getCharCount());
        v.setLevelCount(j.getLevelCount());
        v.setStrategy(j.getStrategy());
        v.setPickedLevel(j.getPickedLevel());
        v.setCandidateCount(j.getCandidateCount());
        v.setDocCount(j.getDocCount());
        v.setStatus(j.getStatus());
        v.setProgress(j.getProgress());
        v.setFailReason(j.getFailReason());
        v.setUploader(j.getUploader());
        v.setCreatedAt(j.getCreatedAt());
        v.setConfirmedBy(j.getConfirmedBy());
        v.setConfirmedAt(j.getConfirmedAt());
        v.setUpdatedBy(j.getUpdatedBy());
        v.setUpdatedAt(j.getUpdatedAt());
        if (withDocs) {
            List<KbSplitDocVO> docs = new ArrayList<>();
            for (KbSplitDoc d : docsOf(j.getId())) {
                docs.add(toDocVO(d));
            }
            v.setDocs(docs);
            // 只有「待确认」才需要体检结论和层级统计；已拆完的任务再解析一遍纯属浪费
            KbSplitPlanner.Plan plan = j.getStatus() == JOB_PENDING ? planOf(j) : null;
            if (plan != null) {
                v.setSignals(plan.signals().note());
                List<KbSplitJobVO.StrategyVO> sv = new ArrayList<>();
                for (KbSplitStrategy s : plan.strategies()) {
                    KbSplitJobVO.StrategyVO o = new KbSplitJobVO.StrategyVO();
                    o.setCode(s.code());
                    o.setName(s.name());
                    o.setBasis(s.basis());
                    o.setAvailable(s.available());
                    o.setReason(s.reason());
                    o.setCount(s.count());
                    o.setAvgChars(s.avgChars());
                    o.setMinChars(s.minChars());
                    o.setMaxChars(s.maxChars());
                    o.setCoverage(s.coverage());
                    o.setAnchorRate(s.anchorRate());
                    o.setScore(s.score());
                    o.setLevel(s.level());
                    o.setMaxLevel(s.maxLevel());
                    sv.add(o);
                }
                v.setStrategies(sv);

                KbSplitPlanner.Candidate cur = plan.byCode(j.getStrategy());
                if (cur == null || !cur.available()) {
                    cur = plan.picked();
                }
                if (cur != null && cur.outline() != null) {
                    v.setStrategy(cur.code());
                    List<KbSplitJobVO.LevelVO> levels = new ArrayList<>();
                    for (KbOutline.LevelStat s : cur.outline().levels()) {
                        KbSplitJobVO.LevelVO lv = new KbSplitJobVO.LevelVO();
                        lv.setLevel(s.level());
                        lv.setCount(s.count());
                        lv.setWithChild(s.withChild());
                        lv.setAvgChars(s.avgChars());
                        lv.setDocCount(s.count());
                        levels.add(lv);
                    }
                    v.setLevels(levels);
                    v.setWarnings(new ArrayList<>(cur.outline().warnings()));
                }
            }
            if (v.getWarnings() == null) {
                v.setWarnings(new ArrayList<>());
            }
            v.getWarnings().addAll(warningsOf(j, docs));
            // 结构分析的提示和这里补的提示可能撞车，去重后只留一句
            v.setWarnings(new ArrayList<>(new LinkedHashSet<>(v.getWarnings())));
        }
        return v;
    }

    /**
     * 详情页要的那份体检结果：几种切法各能拆成什么，只能从原件算出来。
     * PDF 一本要几秒，所以记在内存里；算不出来不拦着人看清单。
     */
    private KbSplitPlanner.Plan planOf(KbSplitJob j) {
        KbSplitPlanner.Plan cached = planCache.get(j.getId());
        if (cached != null) {
            return cached;
        }
        if (!StringUtils.hasText(j.getFilePath())) {
            return null;
        }
        Path src = Paths.get(j.getFilePath());
        if (!Files.exists(src)) {
            return null;
        }
        try {
            KbSplitPlanner.Plan p = plan(src, j.getFileExt());
            remember(j.getId(), p);
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    private void remember(Long jobId, KbSplitPlanner.Plan plan) {
        if (planCache.size() > 30) {
            planCache.clear();
        }
        planCache.put(jobId, plan);
    }

    /** 读一遍原件，把所有能用的切法都试出来 */
    private KbSplitPlanner.Plan plan(Path file, String ext) {
        try {
            if ("pdf".equals(ext)) {
                return KbSplitPlanner.planPdf(file);
            }
            return KbSplitPlanner.planDocx(file, DocumentTextExtractor.extract(file, ext));
        } catch (IOException e) {
            throw BizException.badRequest("原文件读不出来：" + safeMsg(e));
        }
    }

    /** 指定的层是否可用；超范围就退回这条切法自己推荐的那一层 */
    private int pickLevel(KbSplitPlanner.Candidate c, Integer level) {
        int max = Math.max(1, c.outline().maxLevel());
        if (level != null && level >= 1 && level <= max) {
            return level;
        }
        return c.outline().pickedLevel();
    }

    /** 一种切法都用不了时，把原因拼成一句话告诉人，别只说「拆不了」 */
    private String reasons(KbSplitPlanner.Plan plan) {
        StringBuilder sb = new StringBuilder();
        for (KbSplitStrategy s : plan.strategies()) {
            if (!s.available() && StringUtils.hasText(s.reason())) {
                if (sb.length() > 0) {
                    sb.append("；");
                }
                sb.append(s.name()).append("：").append(s.reason());
            }
        }
        return sb.length() == 0 ? "没有可用的切法" : sb.toString();
    }

    private List<String> warningsOf(KbSplitJob j, List<KbSplitDocVO> docs) {
        List<String> w = new ArrayList<>();
        // 「几乎没有正文」由结构分析那边给，这里不重复说
        if (j.getStatus() == JOB_PENDING && docs.size() > 300) {
            w.add("识别出 " + docs.size() + " 份，数量偏多，建议换上一层标题再看一眼");
        }
        return w;
    }

    private KbSplitDocVO toDocVO(KbSplitDoc d) {
        KbSplitDocVO v = new KbSplitDocVO();
        v.setId(d.getId());
        v.setJobId(d.getJobId());
        v.setSeq(d.getSeq());
        v.setTitle(d.getTitle());
        v.setOriginTitle(d.getOriginTitle());
        v.setPath(d.getPath());
        v.setLevel(d.getLevel());
        v.setCharCount(d.getCharCount());
        v.setChildCount(d.getChildCount());
        v.setPreview(d.getPreview());
        v.setStatus(d.getStatus());
        v.setStatusText(statusText(d.getStatus()));
        v.setChunkCount(d.getChunkCount());
        v.setChunkMethod(d.getChunkMethod());
        v.setBaseId(d.getBaseId());
        v.setCreatedAt(d.getCreatedAt());
        v.setUpdatedAt(d.getUpdatedAt());
        return v;
    }

    public static String statusText(Integer status) {
        if (status == null) {
            return "—";
        }
        return switch (status) {
            case DOC_CANDIDATE -> "候选（未确认）";
            case DOC_PARSED -> "已解析待切分";
            case DOC_CHUNKED -> "已切分待审核";
            case DOC_REVIEWED -> "已切分已审核";
            default -> "未知";
        };
    }

    private Path save(MultipartFile file, String ext) {
        try {
            Path dir = Paths.get(uploadDir, "split", "source", LocalDate.now().format(MONTH));
            Files.createDirectories(dir);
            Path target = dir.resolve(UUID.randomUUID().toString().replace("-", "") + "." + ext);
            file.transferTo(target.toAbsolutePath().toFile());
            return target;
        } catch (IOException e) {
            throw BizException.badRequest("文件存不下：" + e.getMessage()
                    + "。检查服务器上 " + uploadDir + " 目录的写权限和磁盘空间");
        }
    }

    private String extOf(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase();
    }

    private String stripExt(String name) {
        int i = name.lastIndexOf('.');
        return i <= 0 ? name : name.substring(0, i);
    }

    /** 子文件的落盘名：序号打头，保证顺序；标题里的路径符号要替掉 */
    private String fileNameOf(KbSplitDoc d) {
        return safeName(nz(d.getSeq()) + "_" + d.getTitle()) + ".docx";
    }

    /** 文件名里不能出现路径分隔符和 Windows 保留字符，标题又常带「/」 */
    private String safeName(String s) {
        String t = s.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").strip();
        if (t.length() > 60) {
            t = t.substring(0, 60);
        }
        return t.isBlank() ? "未命名" : t;
    }

    private int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private String safeMsg(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }

    private LocalDateTime parseStart(String d) {
        try {
            return StringUtils.hasText(d) ? LocalDate.parse(d.trim()).atStartOfDay() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private LocalDateTime parseEnd(String d) {
        try {
            return StringUtils.hasText(d) ? LocalDate.parse(d.trim()).atTime(23, 59, 59) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void deleteQuietly(Path p) {
        try {
            if (p != null) {
                Files.deleteIfExists(p);
            }
        } catch (IOException ignored) {
            // 删不掉就留着，不能因为一个文件让主流程失败
        }
    }

    private void deleteDir(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted((a, b) -> b.getNameCount() - a.getNameCount()).forEach(this::deleteQuietly);
        } catch (IOException ignored) {
            // 同上
        }
    }
}
