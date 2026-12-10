package com.aiinquiry.kb.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.common.PageVO;
import com.aiinquiry.common.auth.AdminContext;
import com.aiinquiry.kb.dto.KbCommitRequest;
import com.aiinquiry.kb.dto.KbDocVO;
import com.aiinquiry.kb.dto.KbParseVO;
import com.aiinquiry.kb.entity.KbBase;
import com.aiinquiry.kb.entity.KbCategory;
import com.aiinquiry.kb.entity.KbChunk;
import com.aiinquiry.kb.entity.KbDoc;
import com.aiinquiry.kb.entity.KbSetting;
import com.aiinquiry.kb.mapper.KbCategoryMapper;
import com.aiinquiry.kb.mapper.KbChunkMapper;
import com.aiinquiry.kb.mapper.KbDocMapper;
import com.aiinquiry.kb.support.DocumentTextExtractor;
import com.aiinquiry.kb.support.KbSplitter;
import com.aiinquiry.kb.support.KbStructuredText;
import com.aiinquiry.kb.support.KbTocClassifier;
import com.aiinquiry.rag.embed.EmbeddingTokenizer;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 文档上传与切片入库。
 *
 * <p>分两步，中间留一个人看的空档：
 * <ol>
 *   <li>上传 → 解析 → 预演切分，只返回「会切成什么样」，一个字都不入库</li>
 *   <li>确认分类 → 真正切 → 落库</li>
 * </ol>
 * 合成一步的话，切歪了只能删了重传；分开以后，分类勾错了换个勾选就行。
 */
@Service
@RequiredArgsConstructor
public class KbDocService {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");

    private final KbDocMapper docMapper;
    private final KbChunkMapper chunkMapper;
    private final KbCategoryMapper categoryMapper;
    private final KbCategoryService categoryService;
    private final KbSettingService settingService;
    private final KbBaseService baseService;
    private final KbTocClassifier tocClassifier;
    private final KbStructuredText structuredText;
    private final EmbeddingTokenizer tokenizer;

    @Value("${kb.upload-dir:./uploads/kb}")
    private String uploadDir;

    // ---------------------------------------------------------------- 上传解析

    /**
     * 存文件、取正文、预演切分。落一行 kb_doc（status=0 待切），不写切片。
     */
    public KbParseVO parse(MultipartFile file, String title, List<Integer> categoryIds) {
        if (file == null || file.isEmpty()) {
            throw BizException.badRequest("没收到文件");
        }
        String original = StringUtils.hasText(file.getOriginalFilename())
                ? file.getOriginalFilename() : "未命名";
        String ext = extOf(original);
        if (!DocumentTextExtractor.supported(ext)) {
            throw BizException.badRequest("只支持 " + String.join(" / ", DocumentTextExtractor.SUPPORTED)
                    + " 这几种格式，传的是 ." + ext);
        }

        Path saved = save(file, ext);
        String text;
        // 和拆分子文档走同一套取文：docx 读真表格成 markdown，pdf 把表格图 OCR 回来。
        // 两个入口各写一套解析，同一份文件切出来的东西一定不一样，早晚要踩
        List<String> parseWarns = new ArrayList<>();
        try {
            text = structuredText.extract(saved, ext, parseWarns);
        } catch (IllegalArgumentException e) {
            // 扫描版 PDF、空文档这类「读不出字」的，删掉刚存的文件，别留垃圾
            deleteQuietly(saved);
            throw BizException.badRequest(e.getMessage());
        } catch (IOException e) {
            deleteQuietly(saved);
            throw BizException.badRequest("文件读不出来：" + e.getMessage() + "。确认文件没有加密或损坏");
        }

        int chars = KbSplitter.count(text);
        if (chars == 0) {
            deleteQuietly(saved);
            throw BizException.badRequest("这个文件里没有可读取的文字");
        }

        // 解析结果另存一份，提交切片时直接读它 —— 重新解析一遍 PDF 要好几秒，没必要
        Path parsedTxt = Paths.get(saved + ".txt");
        try {
            Files.writeString(parsedTxt, text, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // 存不下也不影响本次：提交时会回退成重新解析
        }

        KbDoc doc = new KbDoc();
        doc.setTitle(StringUtils.hasText(title) ? title.trim() : stripExt(original));
        doc.setFileName(original);
        doc.setFilePath(saved.toString());
        doc.setFileSize(file.getSize());
        doc.setFileExt(ext);
        doc.setCharCount(chars);
        doc.setChunkCount(0);
        doc.setCategoryIds(joinIds(categoryIds));
        doc.setStatus(0);
        doc.setUploader(AdminContext.displayName());
        doc.setUploaderId(AdminContext.userId());
        docMapper.insert(doc);

        return preview(doc, text, categoryIds, parseWarns);
    }

    /** 预览：跑一遍切分，按「疾病 → 知识类型」两级汇总，不落库 */
    public KbParseVO preview(KbDoc doc, String text, List<Integer> categoryIds) {
        return preview(doc, text, categoryIds, List.of());
    }

    public KbParseVO preview(KbDoc doc, String text, List<Integer> categoryIds, List<String> parseWarns) {
        KbSetting st = settingService.get();
        List<KbCategory> cats = categoryService.activeByIds(categoryIds);
        if (cats.isEmpty()) {
            throw BizException.badRequest("还没有启用的知识类型。去「知识分类」把内置那几类打开");
        }

        // 解析阶段的提醒排在最前面：图没全识别、没配密钥这些，比切片规则的问题更值得先看
        List<String> warns = new ArrayList<>(parseWarns);
        Map<Integer, KbSplitter.TocMark> marks = analyzeToc(doc, text, cats, warns);
        KbSplitter.Result r = KbSplitter.split(text, cats, st.getChunkMaxChars(), st.getChunkMinChars(), marks);
        warns.addAll(r.warnings());

        Map<Integer, KbParseVO.Group> allByCat = new LinkedHashMap<>();
        Map<String, KbParseVO.DiseaseGroup> byDisease = new LinkedHashMap<>();

        for (KbSplitter.Piece p : r.pieces()) {
            KbParseVO.Group g = allByCat.get(p.categoryId());
            if (g == null) {
                g = newGroup(p.categoryId(), p.categoryName());
                allByCat.put(p.categoryId(), g);
            }
            addTo(g, p);

            String key = p.disease() == null ? "" : p.disease();
            KbParseVO.DiseaseGroup dg = byDisease.get(key);
            if (dg == null) {
                dg = new KbParseVO.DiseaseGroup();
                dg.setDisease(p.disease());
                dg.setChapter(p.chapter());
                dg.setCount(0);
                dg.setChars(0);
                byDisease.put(key, dg);
            }
            dg.setCount(dg.getCount() + 1);
            dg.setChars(dg.getChars() + p.charCount());
            if (dg.getSamples().size() < 3) {
                dg.getSamples().add(sample(p.content()));
            }

            KbParseVO.Group sub = null;
            for (KbParseVO.Group x : dg.getGroups()) {
                if (java.util.Objects.equals(x.getCategoryId(), p.categoryId())) {
                    sub = x;
                    break;
                }
            }
            if (sub == null) {
                sub = newGroup(p.categoryId(), p.categoryName());
                dg.getGroups().add(sub);
            }
            addTo(sub, p);
        }

        KbParseVO vo = new KbParseVO();
        vo.setDocId(doc.getId());
        vo.setTitle(doc.getTitle());
        vo.setFileName(doc.getFileName());
        vo.setFileExt(doc.getFileExt());
        vo.setCharCount(doc.getCharCount());
        vo.setPreviewText(sample(text, 300));
        vo.setDiseaseCount(byDisease.size());
        vo.setDiseases(new ArrayList<>(byDisease.values()));
        vo.setGroups(new ArrayList<>(allByCat.values()));
        vo.setWarnings(warns);
        return vo;
    }

    // ---------------------------------------------------------------- 目录归类（模型）

    /**
     * 把标题清单交给模型标注「哪个是病、哪个是栏目、各属哪类知识」。
     *
     * <p>为什么放在预览阶段：疾病边界一旦错了，切片归属全错，而入库是覆盖式的，
     * 事后才发现只能删了重传。预览时先算出来给人看一眼，是最便宜的纠错点。
     *
     * <p>为什么要把结果落盘：确认入库时会再切一遍，缓存能省掉第二次模型调用，
     * 也保证「预览看到的」和「入库得到的」是同一份标注。
     */
    private Map<Integer, KbSplitter.TocMark> analyzeToc(KbDoc doc, String text,
                                                       List<KbCategory> cats, List<String> warns) {
        Map<Integer, KbSplitter.TocMark> marks = new LinkedHashMap<>();
        List<String> titles = KbSplitter.scanTitles(text);
        if (titles.isEmpty()) {
            return marks;
        }
        if (!tocClassifier.available()) {
            warns.add("没有配置模型密钥，疾病与知识类型退回标题关键词判断。识别不准的可在审核台改");
            return marks;
        }
        try {
            marks = tocClassifier.classify(titles, cats, doc.getTitle());
        } catch (RuntimeException e) {
            warns.add("模型归类失败（" + e.getMessage() + "），已退回标题关键词判断");
            return marks;
        }
        saveTocCache(doc, titles.size(), marks);
        return marks;
    }

    private Path tocCachePath(KbDoc doc) {
        return Paths.get(doc.getFilePath() + ".toc");
    }

    /** 缓存格式：首行「# 标题总数」，其后每行「序号 TAB kind TAB cat」。纯文本，坏了也能手工改 */
    private void saveTocCache(KbDoc doc, int total, Map<Integer, KbSplitter.TocMark> marks) {
        if (!StringUtils.hasText(doc.getFilePath()) || marks.isEmpty()) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(total).append('\n');
        for (Map.Entry<Integer, KbSplitter.TocMark> e : marks.entrySet()) {
            sb.append(e.getKey()).append('\t')
                    .append(e.getValue().kind()).append('\t')
                    .append(e.getValue().cat() == null ? "" : e.getValue().cat()).append('\n');
        }
        try {
            Files.writeString(tocCachePath(doc), sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // 存不下不影响本次预览，只是提交时会重新问一次模型
        }
    }

    private Map<Integer, KbSplitter.TocMark> loadTocCache(KbDoc doc, int expectTitles, List<String> warns) {
        Map<Integer, KbSplitter.TocMark> out = new LinkedHashMap<>();
        if (!StringUtils.hasText(doc.getFilePath())) {
            return out;
        }
        Path p = tocCachePath(doc);
        if (!Files.exists(p)) {
            return out;
        }
        try {
            int total = -1;
            for (String ln : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                if (ln.startsWith("# ")) {
                    total = Integer.parseInt(ln.substring(2).trim());
                    continue;
                }
                String[] f = ln.split("\t");
                if (f.length < 2) {
                    continue;
                }
                out.put(Integer.parseInt(f[0].trim()),
                        new KbSplitter.TocMark(f[1].trim(), f.length > 2 ? f[2].trim() : ""));
            }
            if (total >= 0 && total != expectTitles) {
                warns.add("文档内容和上次分析时不一样了（标题数 " + total + " → " + expectTitles + "），已重新分析目录");
                return new LinkedHashMap<>();
            }
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
        return out;
    }

    private KbParseVO.Group newGroup(Integer categoryId, String categoryName) {
        KbParseVO.Group g = new KbParseVO.Group();
        g.setCategoryId(categoryId);
        g.setCategoryName(categoryId == null ? "未分类" : categoryName);
        g.setCount(0);
        g.setChars(0);
        return g;
    }

    private void addTo(KbParseVO.Group g, KbSplitter.Piece p) {
        g.setCount(g.getCount() + 1);
        g.setChars(g.getChars() + p.charCount());
        if (g.getSamples().size() < 3) {
            g.getSamples().add(sample(p.content()));
        }
    }

    // ---------------------------------------------------------------- 提交切片

    @Transactional
    public KbDocVO commit(Long docId, KbCommitRequest req) {
        KbDoc doc = docMapper.selectById(docId);
        if (doc == null) {
            throw BizException.badRequest("文档不存在，可能已被删除，请重新上传");
        }
        String text = loadParsedText(doc);
        if (!StringUtils.hasText(text)) {
            throw BizException.badRequest("找不到这篇文档的正文缓存，请删除后重新上传");
        }

        List<Integer> ids = req == null ? null : req.getCategoryIds();
        KbSetting st = settingService.get();
        int max = (req != null && req.getMaxChars() != null) ? req.getMaxChars() : st.getChunkMaxChars();

        List<KbCategory> cats = categoryService.activeByIds(ids);
        if (cats.isEmpty()) {
            throw BizException.badRequest("没有可用的分类，无法切分");
        }

        // 优先复用预览时的标注：既省一次模型调用，也保证「预览看到的」就是「入库得到的」
        List<String> warns = new ArrayList<>();
        Map<Integer, KbSplitter.TocMark> marks = loadTocCache(doc, KbSplitter.scanTitles(text).size(), warns);
        if (marks.isEmpty()) {
            marks = analyzeToc(doc, text, cats, warns);
            if (!KbSplitter.scanTitles(text).isEmpty() && marks.isEmpty() && tocClassifier.available()) {
                warns.add("本次没有可用的目录标注，疾病与类型按关键词判定");
            }
        }

        KbSplitter.Result r = KbSplitter.split(text, cats, max, st.getChunkMinChars(), marks);
        if (r.pieces().isEmpty()) {
            throw BizException.badRequest("没切出任何内容：" + String.join("；", r.warnings()));
        }

        // 旧切片落在哪些库，提交后要重算它们的统计（重切可能把片子从头痛挪到眩晕）
        Set<Integer> touched = new HashSet<>();
        for (KbChunk c : chunkMapper.selectList(new LambdaQueryWrapper<KbChunk>()
                .select(KbChunk::getBaseId).eq(KbChunk::getDocId, docId))) {
            if (c.getBaseId() != null) {
                touched.add(c.getBaseId().intValue());
            }
        }

        // 重切等于覆盖：先清掉这篇文档的旧片，否则新旧混在一起，检索会召回到已经改掉的原文
        chunkMapper.delete(new LambdaQueryWrapper<KbChunk>().eq(KbChunk::getDocId, docId));

        String uploader = doc.getUploader() == null ? AdminContext.displayName() : doc.getUploader();
        Integer uploaderId = doc.getUploaderId() == null ? AdminContext.userId() : doc.getUploaderId();

        // 病名 → 库。没识别出病名的，整篇落到「文档标题」这个库 —— 内容不能因为认不出病就丢掉
        Map<String, Integer> baseOf = new HashMap<>();
        int no = 0;
        for (KbSplitter.Piece p : r.pieces()) {
            String disease = (p.disease() == null || p.disease().isBlank()) ? doc.getTitle() : p.disease();
            Integer bid = baseOf.get(disease);
            if (bid == null) {
                KbBase b = baseService.findOrCreate(disease, p.chapter());
                bid = b.getId();
                baseOf.put(disease, bid);
                touched.add(bid);
            }
            KbChunk c = new KbChunk();
            c.setDocId(docId);
            c.setBaseId(bid.longValue());
            c.setCategoryId(p.categoryId());
            c.setSectionPath(p.sectionPath());
            c.setTitle(doc.getTitle());
            c.setChunkNo(++no);
            c.setContent(p.content());
            c.setCharCount(p.charCount());
            if (tokenizer.available()) {
                c.setTokenCount(tokenizer.count(p.content()).tokens());
            }
            c.setMatchHint(p.hint());
            c.setUploader(uploader);
            c.setUploaderId(uploaderId);
            c.setStatus(1);
            c.setAuditStatus(0);
            chunkMapper.insert(c);
        }

        for (Integer bid : touched) {
            baseService.recount(bid);
        }

        doc.setChunkCount(no);
        doc.setCategoryIds(joinIds(ids));
        doc.setStatus(1);
        warns.addAll(r.warnings());
        doc.setFailReason(warns.isEmpty() ? null : String.join("；", warns));
        docMapper.updateById(doc);

        return toVO(doc);
    }

    // ---------------------------------------------------------------- 文档列表

    public PageVO<KbDocVO> list(String keyword, Integer status, Integer page, Integer size) {
        LambdaQueryWrapper<KbDoc> q = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            q.and(w -> w.like(KbDoc::getTitle, kw).or().like(KbDoc::getFileName, kw));
        }
        if (status != null) {
            q.eq(KbDoc::getStatus, status);
        }
        q.orderByDesc(KbDoc::getId);

        long total;
        List<KbDoc> rows;
        if (size != null && size > 0) {
            total = docMapper.selectCount(q);
            rows = total == 0 ? List.of() : docMapper.selectList(q.last(PageVO.limit(page, size)));
        } else {
            rows = docMapper.selectList(q);
            total = rows.size();
        }

        Map<Integer, String> catNames = new HashMap<>();
        for (KbCategory c : categoryMapper.selectList(null)) {
            catNames.put(c.getId(), c.getName());
        }
        List<KbDocVO> vos = new ArrayList<>(rows.size());
        for (KbDoc d : rows) {
            KbDocVO v = toVO(d);
            v.setCategoryNames(namesOf(d.getCategoryIds(), catNames));
            vos.add(v);
        }
        return PageVO.of(total, vos);
    }

    /** 重新解析：文件还在的话重读一遍，用于「原文换了但懒得重传」这种场景 */
    @Transactional
    public KbParseVO reparse(Long docId) {
        KbDoc doc = docMapper.selectById(docId);
        if (doc == null) {
            throw BizException.badRequest("文档不存在");
        }
        Path p = Paths.get(doc.getFilePath());
        if (!Files.exists(p)) {
            throw BizException.badRequest("服务器上找不到这个文件了（可能被清理），请重新上传");
        }
        String text;
        List<String> parseWarns = new ArrayList<>();
        try {
            text = structuredText.extract(p, doc.getFileExt(), parseWarns);
        } catch (IOException | IllegalArgumentException e) {
            throw BizException.badRequest("重新解析失败：" + e.getMessage());
        }
        doc.setCharCount(KbSplitter.count(text));
        docMapper.updateById(doc);
        try {
            Files.writeString(Paths.get(p + ".txt"), text, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // 同上，不影响本次
        }
        return preview(doc, text, parseIds(doc.getCategoryIds()), parseWarns);
    }

    /** 删除文档：切片一起删 —— 留着切片却不留文档，溯源就断了 */
    @Transactional
    public void delete(Long id) {
        KbDoc doc = docMapper.selectById(id);
        if (doc == null) {
            return;
        }
        Set<Integer> touched = new HashSet<>();
        for (KbChunk c : chunkMapper.selectList(new LambdaQueryWrapper<KbChunk>()
                .select(KbChunk::getBaseId).eq(KbChunk::getDocId, id))) {
            if (c.getBaseId() != null) {
                touched.add(c.getBaseId().intValue());
            }
        }
        chunkMapper.delete(new LambdaQueryWrapper<KbChunk>().eq(KbChunk::getDocId, id));
        for (Integer bid : touched) {
            baseService.recount(bid);
        }
        if (StringUtils.hasText(doc.getFilePath())) {
            deleteQuietly(Paths.get(doc.getFilePath()));
            deleteQuietly(Paths.get(doc.getFilePath() + ".txt"));
            deleteQuietly(tocCachePath(doc));
        }
        docMapper.deleteById(id);
    }

    // ---------------------------------------------------------------- 内部

    private Path save(MultipartFile file, String ext) {
        try {
            Path dir = Paths.get(uploadDir, LocalDate.now().format(MONTH));
            Files.createDirectories(dir);
            Path target = dir.resolve(UUID.randomUUID().toString().replace("-", "") + "." + ext);
            file.transferTo(target.toAbsolutePath().toFile());
            return target;
        } catch (IOException e) {
            throw BizException.badRequest("文件存不下：" + e.getMessage()
                    + "。检查服务器上 " + uploadDir + " 目录的写权限和磁盘空间");
        }
    }

    private String loadParsedText(KbDoc doc) {
        Path cached = Paths.get(doc.getFilePath() + ".txt");
        try {
            if (Files.exists(cached)) {
                return Files.readString(cached, StandardCharsets.UTF_8);
            }
            if (StringUtils.hasText(doc.getFilePath()) && Files.exists(Paths.get(doc.getFilePath()))) {
                return DocumentTextExtractor.extract(Paths.get(doc.getFilePath()), doc.getFileExt());
            }
        } catch (IOException | IllegalArgumentException ignored) {
            // 读不到就当没有，下面统一报「请重新上传」
        }
        return null;
    }

    private String extOf(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase();
    }

    private String stripExt(String name) {
        int i = name.lastIndexOf('.');
        return i <= 0 ? name : name.substring(0, i);
    }

    private String sample(String text) {
        return sample(text, 80);
    }

    private String sample(String text, int len) {
        if (text == null) {
            return "";
        }
        String t = text.replaceAll("\\s+", " ").trim();
        return t.length() <= len ? t : t.substring(0, len) + "…";
    }

    private String joinIds(List<Integer> ids) {
        if (ids == null || ids.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (Integer id : ids) {
            if (id == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private List<Integer> parseIds(String joined) {
        if (!StringUtils.hasText(joined)) {
            return List.of();
        }
        List<Integer> out = new ArrayList<>();
        for (String s : joined.split(",")) {
            try {
                out.add(Integer.parseInt(s.trim()));
            } catch (NumberFormatException ignored) {
                // 脏数据跳过，不让一行坏值毁掉整次操作
            }
        }
        return out;
    }

    private String namesOf(String joined, Map<Integer, String> catNames) {
        List<Integer> ids = parseIds(joined);
        if (ids.isEmpty()) {
            return null;
        }
        List<String> names = new ArrayList<>();
        for (Integer id : ids) {
            String n = catNames.get(id);
            if (n != null) {
                names.add(n);
            }
        }
        return String.join("、", names);
    }

    private void deleteQuietly(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException ignored) {
            // 删不掉就留着，不该因为一个临时文件让主流程失败
        }
    }

    private KbDocVO toVO(KbDoc d) {
        KbDocVO v = new KbDocVO();
        v.setId(d.getId());
        v.setTitle(d.getTitle());
        v.setFileName(d.getFileName());
        v.setFileExt(d.getFileExt());
        v.setFileSize(d.getFileSize());
        v.setCharCount(d.getCharCount());
        v.setChunkCount(d.getChunkCount());
        v.setStatus(d.getStatus());
        v.setFailReason(d.getFailReason());
        v.setUploader(d.getUploader());
        v.setCreatedAt(d.getCreatedAt());
        return v;
    }
}
