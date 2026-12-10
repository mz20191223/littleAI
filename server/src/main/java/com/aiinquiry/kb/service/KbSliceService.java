package com.aiinquiry.kb.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.common.auth.AdminContext;
import com.aiinquiry.kb.dto.KbSlicePlanVO;
import com.aiinquiry.kb.dto.KbSliceRequest;
import com.aiinquiry.kb.entity.KbBase;
import com.aiinquiry.kb.entity.KbCategory;
import com.aiinquiry.kb.entity.KbChunk;
import com.aiinquiry.kb.entity.KbSplitDoc;
import com.aiinquiry.kb.mapper.KbBaseMapper;
import com.aiinquiry.kb.mapper.KbCategoryMapper;
import com.aiinquiry.kb.mapper.KbChunkMapper;
import com.aiinquiry.kb.mapper.KbSplitDocMapper;
import com.aiinquiry.kb.support.KbDocxOutline;
import com.aiinquiry.kb.support.KbOutline;
import com.aiinquiry.kb.support.KbSplitter;
import com.aiinquiry.kb.support.KbTextSlicer;
import com.aiinquiry.rag.embed.EmbeddingTokenizer;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 子文档切片：体检 → 推荐切法 → 预览（带知识库与分类）→ 人工改 → 落库。
 *
 * <p><b>为什么分数不参与</b>：拆分那层的几种切法是并列的（书签 / 字号 / 编号各有胜负），
 * 只能试跑打分。切片这层是降级关系（标题 > 编号 > 段落 > 字数），
 * 沿链取第一个可用的即可。加分数只会让人误以为可以比较。
 *
 * <p><b>为什么分类改在「组」上而不是「片」上</b>：一份子文档几十片，
 * 逐片点下拉是点不完的。同一标题下的片几乎必然同类，所以页面上一行是一组，
 * 改一次落一整组。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbSliceService {

    private final KbSplitDocMapper docMapper;
    private final KbChunkMapper chunkMapper;
    private final KbBaseMapper baseMapper;
    private final KbCategoryMapper categoryMapper;
    private final EmbeddingTokenizer tokenizer;

    /** 单片上限的默认值。教材一个证型（表现 + 治法 + 代表方 + 方解）约 300~700 字 */
    private static final int DEFAULT_MAX = 800;
    /** 单片下限：低于它的相邻同路径片合并，「（一）诊断」这种四个字的标题不该单独成条 */
    private static final int DEFAULT_MIN = 150;

    /** 同一份 docx 只读一次：换切法、改参数时页面上要反复出清单 */
    private final Map<Long, List<KbOutline.Block>> blockCache = new ConcurrentHashMap<>();

    /**
     * 子文档文件被重写后必须叫一声。
     *
     * <p>缓存 key 只有 docId，重生成是<b>同名覆盖</b>文件，路径和 id 都不变 ——
     * 不清的话切片仍按旧块走（实测：重生成后「表4-1」还是落在下一组，
     * 看着像没修好，其实改的是缓存里的旧块）。
     */
    public void evict(Long docId) {
        if (docId != null) {
            blockCache.remove(docId);
        }
    }

    // ------------------------------------------------------------ 预览

    public KbSlicePlanVO plan(Long docId, String method, Integer maxChars, Integer overlap) {
        KbSplitDoc doc = require(docId);
        List<KbOutline.Block> blocks = blocksOf(doc);
        KbTextSlicer.Signals signals = KbTextSlicer.signalsOf(blocks);

        int max = maxChars == null || maxChars < 200 ? DEFAULT_MAX : maxChars;
        int ov = overlap == null || overlap < 0 ? 0 : Math.min(overlap, max / 2);

        // 五种都真的跑一遍，卡片上的「预计几片」才是实测而不是估算
        Map<String, KbTextSlicer.Result> tried = new LinkedHashMap<>();
        for (String code : List.of(KbTextSlicer.HEADING, KbTextSlicer.NUMBERING,
                KbTextSlicer.PARAGRAPH, KbTextSlicer.FIXED)) {
            if (KbTextSlicer.whyUnavailable(signals, code) != null) {
                continue;
            }
            try {
                tried.put(code, KbTextSlicer.slice(blocks, code, max, DEFAULT_MIN));
            } catch (RuntimeException e) {
                log.warn("切法 {} 试跑失败：{}", code, e.getMessage());
            }
        }

        String picked = KbTextSlicer.recommend(signals);
        String use = StringUtils.hasText(method) ? method : picked;
        if (KbTextSlicer.AUTO.equals(use)) {
            use = picked;
        }
        KbTextSlicer.Result current = tried.get(use);
        if (current == null) {
            // 选了个不能用的（前端置灰但防手改 URL）：退回推荐的
            use = picked;
            current = tried.get(use);
        }
        if (current == null) {
            throw BizException.badRequest("这份文档切不出内容，可能正文没取到");
        }

        List<KbCategory> cats = enabledCategories();
        List<KbBase> bases = baseMapper.selectList(new LambdaQueryWrapper<KbBase>()
                .eq(KbBase::getStatus, 1)
                .orderByAsc(KbBase::getSort)
                .orderByAsc(KbBase::getId));

        KbSlicePlanVO vo = new KbSlicePlanVO();
        vo.setDocId(docId);
        vo.setDocTitle(doc.getTitle());
        vo.setCharCount(doc.getCharCount());
        vo.setSignals(signals.note());
        vo.setDiagnosis(KbTextSlicer.diagnosisOf(signals, use, current.slices().size()));
        vo.setPickedMethod(picked);
        vo.setMethod(use);
        vo.setTotalSlices(current.slices().size());
        vo.setMaxChars(max);
        vo.setOverlap(ov);

        List<KbSlicePlanVO.MethodVO> methods = new ArrayList<>();
        for (String code : List.of(KbTextSlicer.HEADING, KbTextSlicer.NUMBERING,
                KbTextSlicer.PARAGRAPH, KbTextSlicer.FIXED)) {
            KbSlicePlanVO.MethodVO m = new KbSlicePlanVO.MethodVO();
            m.setCode(code);
            m.setName(KbTextSlicer.nameOf(code));
            m.setBasis(KbTextSlicer.basisOf(code));
            String why = KbTextSlicer.whyUnavailable(signals, code);
            m.setAvailable(why == null);
            m.setReason(why);
            m.setPicked(code.equals(use));
            KbTextSlicer.Result r = tried.get(code);
            if (r != null) {
                m.setSliceCount(r.slices().size());
                int chars = 0;
                for (KbTextSlicer.Slice s : r.slices()) {
                    chars += s.chars();
                }
                m.setAvgChars(r.slices().isEmpty() ? 0 : chars / r.slices().size());
            } else {
                m.setSliceCount(0);
                m.setAvgChars(0);
            }
            methods.add(m);
        }
        vo.setMethods(methods);

        // 知识库：默认拿子文档标题去对同名库，对上就复用，对不上按标题新建
        String want = doc.getTitle() == null ? null : doc.getTitle().strip();
        KbBase hit = null;
        if (want != null) {
            for (KbBase b : bases) {
                if (want.equals(b.getName()) || want.equals(stripPrefix(b.getName()))) {
                    hit = b;
                    break;
                }
            }
        }
        vo.setBaseId(hit == null ? null : hit.getId());
        vo.setBaseName(want);
        List<KbSlicePlanVO.BaseVO> baseVOs = new ArrayList<>();
        for (KbBase b : bases) {
            KbSlicePlanVO.BaseVO bv = new KbSlicePlanVO.BaseVO();
            bv.setId(b.getId());
            bv.setName(b.getName());
            bv.setChunkCount(b.getChunkCount() == null ? 0 : b.getChunkCount());
            baseVOs.add(bv);
        }
        vo.setBases(baseVOs);

        // 分组 + 归好类
        List<KbSlicePlanVO.GroupVO> groups = new ArrayList<>();
        int seq = 0;
        for (KbTextSlicer.Group g : current.groups()) {
            KbSlicePlanVO.GroupVO gv = new KbSlicePlanVO.GroupVO();
            gv.setKey(g.key());
            gv.setTitle(g.title());
            gv.setPath(g.path());
            gv.setSliceCount(g.sliceCount());
            gv.setCharCount(g.chars());
            KbSplitter.CategoryHit ch = autoAssign(g, seq, cats);
            seq++;
            if (ch != null) {
                gv.setCategoryId(ch.category().getId());
                gv.setCategoryName(ch.category().getName());
                gv.setMatchType(ch.type());
            }
            List<KbSlicePlanVO.SliceVO> svs = new ArrayList<>();
            for (KbTextSlicer.Slice s : g.slices()) {
                KbSlicePlanVO.SliceVO sv = new KbSlicePlanVO.SliceVO();
                sv.setNo(s.no());
                sv.setCharCount(s.chars());
                sv.setPreview(cut(s.content(), 120));
                // 预览只给开头，核对归属时经常要看全片（尤其「病因病机」这种被切成两片的），
                // 一次带回去比再开接口省事：全书加起来也就几十 KB
                sv.setContent(s.content());
                svs.add(sv);
            }
            gv.setSlices(svs);
            groups.add(gv);
        }
        vo.setGroups(groups);

        List<String> warns = new ArrayList<>(current.warnings());
        int untyped = 0;
        for (KbSlicePlanVO.GroupVO g : groups) {
            if (g.getCategoryId() == null) {
                untyped++;
            }
        }
        if (untyped > 0) {
            warns.add(untyped + " 组没对上已有分类，需要你指定：关联已有、新建，或这组不入库");
        }
        if (hit == null && want != null) {
            warns.add("还没有「" + want + "」这个知识库，确认切片时会新建");
        }
        vo.setWarnings(warns);
        return vo;
    }

    // ------------------------------------------------------------ 执行

    @Transactional
    public KbSlicePlanVO execute(Long docId, KbSliceRequest req) {
        KbSplitDoc doc = require(docId);
        List<KbOutline.Block> blocks = blocksOf(doc);
        KbTextSlicer.Signals signals = KbTextSlicer.signalsOf(blocks);

        int max = req.getMaxChars() == null || req.getMaxChars() < 200 ? DEFAULT_MAX : req.getMaxChars();
        int ov = req.getOverlap() == null || req.getOverlap() < 0 ? 0 : Math.min(req.getOverlap(), max / 2);
        String use = StringUtils.hasText(req.getMethod()) ? req.getMethod() : KbTextSlicer.recommend(signals);
        if (KbTextSlicer.AUTO.equals(use)) {
            use = KbTextSlicer.recommend(signals);
        }
        if (KbTextSlicer.whyUnavailable(signals, use) != null) {
            throw BizException.badRequest("这份文档用不了「" + KbTextSlicer.nameOf(use) + "」："
                    + KbTextSlicer.whyUnavailable(signals, use));
        }

        KbTextSlicer.Result result = KbTextSlicer.slice(blocks, use, max, DEFAULT_MIN);
        if (result.slices().isEmpty()) {
            throw BizException.badRequest("一片都没切出来，换成按固定字数再试");
        }

        KbBase base = resolveBase(req, doc);
        List<KbCategory> cats = enabledCategories();
        Map<String, KbSliceRequest.Assign> assigns = new HashMap<>();
        if (req.getAssigns() != null) {
            for (KbSliceRequest.Assign a : req.getAssigns()) {
                if (a != null && StringUtils.hasText(a.getKey())) {
                    assigns.put(a.getKey(), a);
                }
            }
        }

        // 重切：旧片整批删掉再写。留着会出现「同一份子文档两套切片」，
        // 检索时同一个知识点被召回两次
        chunkMapper.delete(new LambdaQueryWrapper<KbChunk>().eq(KbChunk::getSplitDocId, docId));

        String uploader = AdminContext.displayName();
        Integer uid = AdminContext.userId();
        String param = max + "|" + ov;
        int no = 0;
        int skipped = 0;
        int seq = 0;
        Map<Integer, Integer> plusCategory = new LinkedHashMap<>();

        for (KbTextSlicer.Group g : result.groups()) {
            KbSliceRequest.Assign a = assigns.get(g.key());
            int curSeq = seq++;
            if (a != null && Boolean.TRUE.equals(a.getSkip())) {
                skipped += g.sliceCount();
                continue;
            }
            Integer catId = null;
            if (a != null && a.getCategoryId() != null) {
                catId = a.getCategoryId();
            } else if (a != null && StringUtils.hasText(a.getNewCategoryName())) {
                catId = createCategory(a.getNewCategoryName().strip(), base.getId());
            } else {
                KbSplitter.CategoryHit ch = autoAssign(g, curSeq, cats);
                if (ch != null) {
                    catId = ch.category().getId();
                }
            }

            for (KbTextSlicer.Slice s : g.slices()) {
                no++;
                KbChunk c = new KbChunk();
                c.setSplitDocId(docId);
                c.setBaseId(base.getId() == null ? null : base.getId().longValue());
                c.setCategoryId(catId);
                c.setTitle(cut(g.title(), 180));
                c.setSectionPath(cut(g.path(), 480));
                c.setChunkNo(no);
                c.setChunkMethod(use);
                c.setChunkParam(param);
                c.setContent(withOverlap(s.content(), ov, g.slices(), s));
                c.setCharCount(s.chars());
                // 刚切出来就把 token 数算好：列表要显示它判断「要不要续切」，
                // 等前端点开再算等于每次翻页都重算一遍。分词器不可用时不写，
                // 免得估出来的数落库以后被当成精确值。
                if (tokenizer.available()) {
                    c.setTokenCount(tokenizer.count(c.getContent()).tokens());
                }
                c.setMatchHint(cut(s.hint(), 180));
                c.setUploader(uploader);
                c.setUploaderId(uid);
                c.setStatus(1);
                // 刚切出来的内容没人看过，显式落待审核：靠数据库默认值也行，但换个环境少一张表就成 null
                c.setAuditStatus(0);
                c.setCreatedAt(LocalDateTime.now());
                c.setUpdatedAt(LocalDateTime.now());
                chunkMapper.insert(c);
                if (catId != null) {
                    plusCategory.merge(catId, 1, Integer::sum);
                }
            }
        }

        if (no == 0) {
            throw BizException.badRequest("所有组都被设成了「不入库」，没有可写的切片");
        }

        // 子文档状态推进到「已切分待审核」
        doc.setStatus(2);
        doc.setChunkCount(no);
        doc.setChunkMethod(use);
        doc.setBaseId(base.getId());
        doc.setUpdatedAt(LocalDateTime.now());
        docMapper.updateById(doc);

        // 库的计数与文档数重算一遍，避免多次重切后累加失真
        recountBase(base.getId());
        log.info("子文档 {} 切片完成：{} 片（跳过 {} 片），切法 {}，库 {}",
                docId, no, skipped, use, base.getName());
        return plan(docId, use, max, ov);
    }

    // ------------------------------------------------------------ 内部

    /**
     * 自动判一组的归属。预览和落库必须走同一个方法 ——
     * 分开写就会出现「预览显示疾病概述、存进去是空的」这种事。
     *
     * @param seq 这一组在全文里的序号（0 起）。用来兜住「文档开头那段概述」：
     *            它标题就是病名，任何分类名都对不上，但内容百分之百是概述
     */
    private KbSplitter.CategoryHit autoAssign(KbTextSlicer.Group g, int seq, List<KbCategory> cats) {
        // 【附】多寐、【附一】吐酸、【附二】嘈杂：教材附在主病后面的独立小病。
        // 它们的证型跟主病不是一套，混进「证型表现」会让不寐的问诊问出多寐的证型，
        // 所以整组归「附病」——内容照样入库可查，只是不进辨证候选池。
        if (g.path() != null && g.path().contains("【附")) {
            KbSplitter.CategoryHit fu = byName(cats, "附病");
            if (fu != null) {
                return fu;
            }
        }
        KbSplitter.CategoryHit ch = matchPath(g.path(), cats);
        if (ch == null && seq == 0 && (g.path() == null || !g.path().contains("/"))) {
            // 文档开头那段就是病名本身，内容百分之百是概述。
            // 但客户库里的 code 是 cat_12 这种编号，byCode 查不到内置的 disease_overview，
            // 所以再按名字兜一次。
            ch = byCode(cats, "disease_overview");
            if (ch == null) {
                ch = byName(cats, "疾病概述", "概述");
            }
        }
        return ch;
    }

    /** 按分类名取，名字里含任一个候选即可（长的先试，避免「概述」抢走「疾病概述」） */
    private KbSplitter.CategoryHit byName(List<KbCategory> cats, String... names) {
        for (String n : names) {
            for (KbCategory c : cats) {
                if (c.getName() != null && c.getName().strip().contains(n)) {
                    return new KbSplitter.CategoryHit(c, "position");
                }
            }
        }
        return null;
    }

    /** 按 code 取一个内置分类，没有就返回 null（客户可能把它停用了） */
    private KbSplitter.CategoryHit byCode(List<KbCategory> cats, String code) {
        for (KbCategory c : cats) {
            if (code.equals(c.getCode())) {
                return new KbSplitter.CategoryHit(c, "position");
            }
        }
        return null;
    }

    /**
     * 按路径从细到粗找归属分类。
     *
     * <p>为什么不只看片自己的标题：教材里证型的标题是「1.风寒头痛」，
     * 和任何分类名都不沾边 —— 只比自己的话九个证型全部落成「未匹配」，
     * 人工得一组一组点。但它上层是 {@code 【辨证论治】}，那才是「证型表现」。
     * 所以从叶子往上回溯，谁先命中用谁。
     */
    private KbSplitter.CategoryHit matchPath(String path, List<KbCategory> cats) {        if (path == null || path.isBlank()) {
            return null;
        }
        String[] segs = path.split("/");
        for (int i = segs.length - 1; i >= 0; i--) {
            KbSplitter.CategoryHit hit = KbSplitter.match(segs[i], cats);
            if (hit != null) {
                // 靠父级命中的，标明「继承」，免得让人以为这一条标题自己就叫这个分类
                return i == segs.length - 1 ? hit
                        : new KbSplitter.CategoryHit(hit.category(), "inherited");
            }
        }
        return null;
    }

    /** 重叠：把同组上一片的末尾几个字接到这一片开头，避免一句话被断开后两边都读不通 */
    private String withOverlap(String content, int ov, List<KbTextSlicer.Slice> group,
                               KbTextSlicer.Slice self) {
        if (ov <= 0) {
            return content;
        }
        // 只在同一个组内往前找。跨组重叠会把上一组的尾巴带进这一组，
        // 等于给「调护」那片塞进「辨证论治」的最后一句，比断开更糟
        int idx = -1;
        for (int i = 0; i < group.size(); i++) {
            if (group.get(i).no() == self.no()) {
                idx = i;
                break;
            }
        }
        if (idx <= 0) {
            return content;
        }
        String p = group.get(idx - 1).content();
        String tail = p.length() <= ov ? p : p.substring(p.length() - ov);
        return tail + "\n" + content;
    }

    private KbBase resolveBase(KbSliceRequest req, KbSplitDoc doc) {
        if (req.getBaseId() != null) {
            KbBase b = baseMapper.selectById(req.getBaseId());
            if (b == null) {
                throw BizException.badRequest("选的知识库不在了，刷新页面重来");
            }
            return b;
        }
        String name = StringUtils.hasText(req.getBaseName()) ? req.getBaseName().strip()
                : (doc.getTitle() == null ? "未命名" : doc.getTitle().strip());
        KbBase exist = baseMapper.selectOne(new LambdaQueryWrapper<KbBase>()
                .eq(KbBase::getName, name).last("limit 1"));
        if (exist != null) {
            return exist;
        }
        KbBase b = new KbBase();
        b.setName(name);
        b.setChapter(doc.getPath());
        b.setRemark("由子文档「" + doc.getTitle() + "」切片时自动建立");
        b.setDocCount(0);
        b.setChunkCount(0);
        b.setSort(0);
        b.setStatus(1);
        b.setCreatedAt(LocalDateTime.now());
        b.setUpdatedAt(LocalDateTime.now());
        baseMapper.insert(b);
        return b;
    }

    /** 新建分类：同名的不重复建，返回已有那个的 id */
    private Integer createCategory(String name, Integer baseId) {
        KbCategory exist = categoryMapper.selectOne(new LambdaQueryWrapper<KbCategory>()
                .eq(KbCategory::getName, name).last("limit 1"));
        if (exist != null) {
            return exist.getId();
        }
        KbCategory c = new KbCategory();
        c.setName(cut(name, 60));
        // code 在库里是 NOT NULL，自建分类也得给一个。
        // 用 custom_ 前缀 + 时间戳，保证唯一且一眼能看出「这是人工建的，代码里没有按它取用」
        c.setCode("custom_" + Long.toHexString(System.currentTimeMillis()));
        c.setBuiltin(0);
        c.setBaseId(baseId);
        c.setRemark("切片时按文档标题新建");
        Integer maxSort = 100;
        List<KbCategory> all = categoryMapper.selectList(null);
        for (KbCategory x : all) {
            if (x.getSort() != null && x.getSort() > maxSort) {
                maxSort = x.getSort();
            }
        }
        c.setSort(maxSort + 10);
        c.setStatus(1);
        c.setCreatedAt(LocalDateTime.now());
        c.setUpdatedAt(LocalDateTime.now());
        categoryMapper.insert(c);
        return c.getId();
    }

    private void recountBase(Integer baseId) {
        KbBase b = baseMapper.selectById(baseId);
        if (b == null) {
            return;
        }
        Long n = chunkMapper.selectCount(new LambdaQueryWrapper<KbChunk>()
                .eq(KbChunk::getBaseId, baseId));
        b.setChunkCount(n == null ? 0 : n.intValue());
        b.setUpdatedAt(LocalDateTime.now());
        baseMapper.updateById(b);
    }

    private List<KbCategory> enabledCategories() {
        return categoryMapper.selectList(new LambdaQueryWrapper<KbCategory>()
                .eq(KbCategory::getStatus, 1)
                .orderByAsc(KbCategory::getSort)
                .orderByAsc(KbCategory::getId));
    }

    private KbSplitDoc require(Long docId) {
        KbSplitDoc doc = docMapper.selectById(docId);
        if (doc == null) {
            throw BizException.badRequest("这条子文档不在了，刷新页面看看");
        }
        if (!StringUtils.hasText(doc.getFilePath())) {
            throw BizException.badRequest("这份子文档还没有生成文件，先在拆分页确认生成");
        }
        return doc;
    }

    private List<KbOutline.Block> blocksOf(KbSplitDoc doc) {
        List<KbOutline.Block> cached = blockCache.get(doc.getId());
        if (cached != null) {
            return cached;
        }
        Path p = Paths.get(doc.getFilePath());
        if (!Files.exists(p)) {
            throw BizException.badRequest("子文档文件不在了（可能被清理），请重新生成");
        }
        String name = p.getFileName().toString().toLowerCase();
        if (!name.endsWith(".docx")) {
            throw BizException.badRequest("现在只支持对 .docx 子文档切片");
        }
        try {
            List<KbOutline.Block> blocks = KbDocxOutline.readBlocks(p);
            if (blockCache.size() > 40) {
                blockCache.clear();
            }
            blockCache.put(doc.getId(), blocks);
            return blocks;
        } catch (IOException e) {
            throw BizException.badRequest("读不出这份子文档：" + e.getMessage());
        }
    }

    private static String stripPrefix(String s) {
        if (s == null) {
            return "";
        }
        return s.replaceFirst("^第[一二三四五六七八九十百零]+[章节][\\s　:：、]*", "").strip();
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
