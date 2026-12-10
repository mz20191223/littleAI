package com.aiinquiry.kb.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.common.PageVO;
import com.aiinquiry.common.auth.AdminContext;
import com.aiinquiry.kb.dto.KbChunkAuditRequest;
import com.aiinquiry.kb.dto.KbChunkAuditSummaryVO;
import com.aiinquiry.kb.dto.KbChunkQuery;
import com.aiinquiry.kb.dto.KbChunkSaveRequest;
import com.aiinquiry.kb.dto.KbChunkVO;
import com.aiinquiry.kb.entity.KbCategory;
import com.aiinquiry.kb.entity.KbChunk;
import com.aiinquiry.kb.mapper.KbCategoryMapper;
import com.aiinquiry.kb.mapper.KbChunkMapper;
import com.aiinquiry.kb.support.KbSplitter;
import com.aiinquiry.rag.embed.EmbeddingTokenizer;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识切片：可看、可改、可停用。
 *
 * <p>这里刻意不提供「新增一条切片」—— 切片只能由文档切出来。允许手写一条
 * 游离于文档之外的切片，等于给溯源开了个后门：将来结论引用了它，点「查看原文」
 * 找不到任何文件。要补内容就补到源文档里重切，或者干脆新建一篇文档。
 */
@Service
@RequiredArgsConstructor
public class KbChunkService {

    private final KbChunkMapper mapper;
    private final KbCategoryMapper categoryMapper;
    private final com.aiinquiry.admin.mapper.AdminUserMapper adminUserMapper;
    private final EmbeddingTokenizer tokenizer;
    /** 停用/删除切片时要顺手清掉它的向量，否则库里留孤儿点还会被召回 */
    private final com.aiinquiry.rag.service.RagIndexService ragIndexService;

    public PageVO<KbChunkVO> list(KbChunkQuery f) {
        LambdaQueryWrapper<KbChunk> q = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(f.getKeyword())) {
            String kw = f.getKeyword().trim();
            q.and(w -> w.like(KbChunk::getContent, kw).or().like(KbChunk::getTitle, kw));
        }
        if (f.getBaseId() != null && f.getBaseId() > 0) {
            q.eq(KbChunk::getBaseId, f.getBaseId());
        }
        Integer categoryId = f.getCategoryId();
        if (categoryId != null && categoryId > 0) {
            q.eq(KbChunk::getCategoryId, categoryId);
        }
        if (categoryId != null && categoryId == 0) {
            q.isNull(KbChunk::getCategoryId);   // 0 表示「只看未分类」
        }
        if (f.getStatus() != null) {
            q.eq(KbChunk::getStatus, f.getStatus());
        }
        if (f.getAuditStatus() != null) {
            q.eq(KbChunk::getAuditStatus, f.getAuditStatus());
        }
        if (f.getEmbedStatus() != null) {
            q.eq(KbChunk::getEmbedStatus, f.getEmbedStatus());
        }
        if (f.getDocId() != null) {
            q.eq(KbChunk::getDocId, f.getDocId());
        }
        applyPerson(q, f.getPersonField(), f.getPerson());
        applyTime(q, f.getTimeField(), f.getDateFrom(), f.getDateTo());
        q.orderByDesc(KbChunk::getId);

        long total;
        List<KbChunk> rows;
        Integer size = f.getSize();
        if (size != null && size > 0) {
            total = mapper.selectCount(q);
            rows = total == 0 ? List.of() : mapper.selectList(q.last(PageVO.limit(f.getPage(), size)));
        } else {
            rows = mapper.selectList(q);
            total = rows.size();
        }
        backfillTokens(rows);
        return PageVO.of(total, toVOs(rows));
    }

    /**
     * 人员筛选。没指定维度时四个人都匹配 ——
     * 「张三跟这条切片有没有关系」比「张三是不是上传人」更接近查人的实际意图。
     */
    private void applyPerson(LambdaQueryWrapper<KbChunk> q, String field, String person) {
        if (!StringUtils.hasText(person)) {
            return;
        }
        String p = person.trim();
        switch (field == null ? "" : field) {
            case "uploader" -> q.eq(KbChunk::getUploader, p);
            case "audit" -> q.eq(KbChunk::getAuditBy, p);
            case "embed" -> q.eq(KbChunk::getEmbedBy, p);
            case "update" -> q.eq(KbChunk::getUpdatedBy, p);
            default -> q.and(w -> w.eq(KbChunk::getUploader, p)
                    .or().eq(KbChunk::getAuditBy, p)
                    .or().eq(KbChunk::getEmbedBy, p)
                    .or().eq(KbChunk::getUpdatedBy, p));
        }
    }

    /**
     * 时间筛选。只按一个维度，默认上传时间。
     *
     * <p>起止都按「天」算：日期选择器给的是 {@code yyyy-MM-dd}，
     * 截止日取 23:59:59，否则「筛到今天」会把今天下午的记录漏掉。
     * 时间点字段可能为 null（还没审核/还没入库），MySQL 的 {@code >=} 对 null 不成立，
     * 自动被排除 —— 这正好是想要的，筛「11-23 入库的」不该把未入库的带出来。
     */
    private void applyTime(LambdaQueryWrapper<KbChunk> q, String field, String from, String to) {
        LocalDateTime start = parseStart(from);
        LocalDateTime end = parseEnd(to);
        if (start == null && end == null) {
            return;
        }
        switch (field == null ? "" : field) {
            case "audit" -> {
                if (start != null) {
                    q.ge(KbChunk::getAuditAt, start);
                }
                if (end != null) {
                    q.le(KbChunk::getAuditAt, end);
                }
            }
            case "embed" -> {
                if (start != null) {
                    q.ge(KbChunk::getEmbeddedAt, start);
                }
                if (end != null) {
                    q.le(KbChunk::getEmbeddedAt, end);
                }
            }
            case "update" -> {
                if (start != null) {
                    q.ge(KbChunk::getUpdatedAt, start);
                }
                if (end != null) {
                    q.le(KbChunk::getUpdatedAt, end);
                }
            }
            default -> {
                if (start != null) {
                    q.ge(KbChunk::getCreatedAt, start);
                }
                if (end != null) {
                    q.le(KbChunk::getCreatedAt, end);
                }
            }
        }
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

    /**
     * 人员下拉的候选名单：后台全部启用用户。
     *
     * <p>不从切片表 distinct —— 那样只有「已经干过活的人」才出现，
     * 新同事一条都筛不出来反而更困惑。代价是会出现「选了他但一条都没有」的空结果，
     * 这个可以接受：至少能确认「他确实没传过东西」。
     *
     * <p>切片表存的是<b>显示名快照</b>，所以这里的 value 也用显示名，
     * 用 id 对不上（人员改名后历史记录仍是旧名字）。
     */
    public List<Map<String, Object>> people() {
        List<com.aiinquiry.admin.entity.AdminUser> users = adminUserMapper.selectList(
                new LambdaQueryWrapper<com.aiinquiry.admin.entity.AdminUser>()
                        .eq(com.aiinquiry.admin.entity.AdminUser::getStatus, 1)
                        .orderByAsc(com.aiinquiry.admin.entity.AdminUser::getId));
        List<Map<String, Object>> out = new ArrayList<>(users.size());
        for (com.aiinquiry.admin.entity.AdminUser u : users) {
            String display = u.getDisplayName() == null || u.getDisplayName().isBlank()
                    ? u.getUsername() : u.getDisplayName();
            Map<String, Object> m = new HashMap<>();
            m.put("id", u.getId());
            m.put("name", display);
            m.put("username", u.getUsername());
            out.add(m);
        }
        return out;
    }

    /**
     * 老数据的 {@code token_count} 是空的（加列之前就有）。第一次被查到时就地补算并写回，
     * 之后走字段不再算 —— 列表每次分页都重算 20 遍分词没有意义。
     *
     * <p>分词器不可用的环境（本地开发没拉模型）**不写回**：估算值一旦落库，
     * 生产环境读到就当成精确值了，而它本来只是粗略折算。
     */
    private void backfillTokens(List<KbChunk> rows) {
        if (!tokenizer.available()) {
            return;
        }
        for (KbChunk c : rows) {
            if (c.getTokenCount() != null || c.getContent() == null || c.getContent().isEmpty()) {
                continue;
            }
            int n = tokenizer.count(c.getContent()).tokens();
            c.setTokenCount(n);
            LambdaUpdateWrapper<KbChunk> w = new LambdaUpdateWrapper<>();
            w.eq(KbChunk::getId, c.getId()).set(KbChunk::getTokenCount, n);
            mapper.update(null, w);
        }
    }

    public KbChunkVO detail(Long id) {
        KbChunk c = mapper.selectById(id);
        if (c == null) {
            throw BizException.badRequest("切片不存在，可能已被删除");
        }
        return toVOs(List.of(c)).get(0);
    }

    @Transactional
    public KbChunkVO update(Long id, KbChunkSaveRequest req) {
        KbChunk c = mapper.selectById(id);
        if (c == null) {
            throw BizException.badRequest("切片不存在，可能已被删除");
        }
        String content = req.getContent() == null ? "" : req.getContent().trim();
        if (content.isEmpty()) {
            throw BizException.badRequest("内容不能为空；不想让它生效就把它停用，别清空");
        }
        // 正文改过就得重新审：审核认的是「当时看到的那段字」，改完还挂「已通过」等于审核白做
        boolean contentChanged = !content.equals(c.getContent() == null ? "" : c.getContent().trim());
        if (req.getCategoryId() != null && req.getCategoryId() > 0) {
            if (categoryMapper.selectById(req.getCategoryId()) == null) {
                throw BizException.badRequest("选择的分类不存在，可能已被删除");
            }
            c.setCategoryId(req.getCategoryId());
        } else if (req.getCategoryId() != null) {
            c.setCategoryId(null);   // 0 表示改成未分类
        }
        c.setContent(content);
        c.setCharCount(KbSplitter.count(content));
        if (contentChanged && tokenizer.available()) {
            c.setTokenCount(tokenizer.count(content).tokens());
        }
        if (req.getStatus() != null) {
            c.setStatus(req.getStatus());
        }
        // 表上的 updated_at 只写了 DEFAULT CURRENT_TIMESTAMP、没有 ON UPDATE，
        // 所以改一次不显式赋值它就永远是创建时间，「按更新时间筛」会筛出假结果。
        c.setUpdatedBy(AdminContext.displayName());
        c.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(c);
        if (contentChanged) {
            // updateById 的默认策略会跳过 null 字段，清不掉旧的审核人，所以这几个字段单独一条更新。
            // 同时把向量状态一起打回 0：正文换了，库里存的还是旧内容的向量，留着比没有更糟 ——
            // 检索会命中一条内容早已改掉的切片，而且看不出哪里不对。
            LambdaUpdateWrapper<KbChunk> reset = new LambdaUpdateWrapper<>();
            reset.eq(KbChunk::getId, id)
                    .set(KbChunk::getAuditStatus, 0)
                    .set(KbChunk::getAuditBy, null)
                    .set(KbChunk::getAuditAt, null)
                    .set(KbChunk::getAuditRemark, null)
                    .set(KbChunk::getEmbedStatus, 0)
                    .set(KbChunk::getEmbedParts, 0)
                    .set(KbChunk::getEmbedError, null)
                    .set(KbChunk::getTokenCount,
                            tokenizer.available() ? tokenizer.count(content).tokens() : null);
            mapper.update(null, reset);
            c.setAuditStatus(0);
            c.setAuditBy(null);
            c.setAuditAt(null);
            c.setAuditRemark(null);
            c.setEmbedStatus(0);
            c.setEmbedParts(0);
            c.setEmbedError(null);
            if (tokenizer.available()) {
                c.setTokenCount(tokenizer.count(content).tokens());
            } else {
                c.setTokenCount(null);
            }
        }
        return toVOs(List.of(c)).get(0);
    }

    @Transactional
    public void setStatus(Long id, Integer status) {
        KbChunk c = mapper.selectById(id);
        if (c == null) {
            throw BizException.badRequest("切片不存在，可能已被删除");
        }
        int next = status == null || status == 0 ? 0 : 1;
        c.setStatus(next);
        mapper.updateById(c);
        if (next == 0) {
            // 停用 = 从检索池里拿掉。只改 status 不删向量的话，检索照旧能命中它 ——
            // status 只是业务开关，向量库里没有这个字段
            ragIndexService.deleteVectors(id);
            mapper.update(null, new LambdaUpdateWrapper<KbChunk>()
                    .eq(KbChunk::getId, id)
                    .set(KbChunk::getEmbedStatus, 0)
                    .set(KbChunk::getEmbedParts, 0));
        }
    }

    @Transactional
    public void delete(Long id) {
        ragIndexService.deleteVectors(id);
        mapper.deleteById(id);
    }

    // ---------------------------------------------------------------- 审核

    /**
     * 审一批切片（单条也是传一个 ID）。
     *
     * <p>不走「逐条查出来改」：一条 update 带 in 条件就够了，几百条也是一次往返。
     * 代价是跳过「切片存不存在」的校验 —— 不存在的 ID 直接被忽略，返回的改动条数
     * 就是真实生效数，前端拿它做提示，不会出现「提示审了 5 条实际只有 3 条」。
     */
    @Transactional
    public int audit(List<Long> ids, Integer auditStatus, String remark) {
        if (ids == null || ids.isEmpty()) {
            throw BizException.badRequest("没有选中任何切片");
        }
        int st = checkAuditStatus(auditStatus);
        LambdaUpdateWrapper<KbChunk> w = new LambdaUpdateWrapper<>();
        w.in(KbChunk::getId, ids)
                .set(KbChunk::getAuditStatus, st)
                .set(KbChunk::getAuditBy, AdminContext.displayName())
                .set(KbChunk::getAuditAt, LocalDateTime.now())
                .set(KbChunk::getAuditRemark, clean(remark))
                .set(KbChunk::getUpdatedAt, LocalDateTime.now());
        return mapper.update(null, w);
    }

    /**
     * 把当前范围内**所有待审核**的一次性审掉。
     *
     * <p>条件里写死 {@code audit_status=0}，不是「把匹配的都改成通过」：
     * 已经驳回的切片需要人工看第二眼，一键通过把它抹平，等于驳回按钮失效。
     */
    @Transactional
    public int auditPending(KbChunkAuditRequest req) {
        int st = checkAuditStatus(req.getAuditStatus());
        LambdaUpdateWrapper<KbChunk> w = new LambdaUpdateWrapper<>();
        w.eq(KbChunk::getAuditStatus, 0);
        if (req.getDocId() != null) {
            w.eq(KbChunk::getDocId, req.getDocId());
        }
        if (req.getBaseId() != null) {
            w.eq(KbChunk::getBaseId, req.getBaseId());
        }
        if (req.getCategoryId() != null && req.getCategoryId() > 0) {
            w.eq(KbChunk::getCategoryId, req.getCategoryId());
        }
        if (req.getCategoryId() != null && req.getCategoryId() == 0) {
            w.isNull(KbChunk::getCategoryId);   // 0 = 未分类，和列表口径一致
        }
        w.set(KbChunk::getAuditStatus, st)
                .set(KbChunk::getAuditBy, AdminContext.displayName())
                .set(KbChunk::getAuditAt, LocalDateTime.now())
                .set(KbChunk::getAuditRemark, clean(req.getRemark()))
                .set(KbChunk::getUpdatedAt, LocalDateTime.now());
        return mapper.update(null, w);
    }

    /** 三个状态的计数，给前端标签页上的数字用 */
    public KbChunkAuditSummaryVO auditSummary(Long docId, Long baseId, Integer categoryId) {
        KbChunkAuditSummaryVO v = new KbChunkAuditSummaryVO();
        v.setPending(countByAudit(0, docId, baseId, categoryId));
        v.setPassed(countByAudit(1, docId, baseId, categoryId));
        v.setRejected(countByAudit(2, docId, baseId, categoryId));
        v.setTotal(v.getPending() + v.getPassed() + v.getRejected());
        v.setUnembedded(countUnembedded(docId, baseId, categoryId));
        return v;
    }

    /** 已通过、已启用、还没进向量库的条数。和「一键入库」处理的范围是同一个口径 */
    private long countUnembedded(Long docId, Long baseId, Integer categoryId) {
        LambdaQueryWrapper<KbChunk> q = new LambdaQueryWrapper<>();
        q.eq(KbChunk::getAuditStatus, 1).eq(KbChunk::getStatus, 1);
        q.and(w -> w.isNull(KbChunk::getEmbedStatus).or().ne(KbChunk::getEmbedStatus, 1));
        if (docId != null) {
            q.eq(KbChunk::getDocId, docId);
        }
        if (baseId != null) {
            q.eq(KbChunk::getBaseId, baseId);
        }
        if (categoryId != null && categoryId > 0) {
            q.eq(KbChunk::getCategoryId, categoryId);
        }
        if (categoryId != null && categoryId == 0) {
            q.isNull(KbChunk::getCategoryId);
        }
        return mapper.selectCount(q);
    }

    private long countByAudit(int auditStatus, Long docId, Long baseId, Integer categoryId) {
        LambdaQueryWrapper<KbChunk> q = new LambdaQueryWrapper<>();
        q.eq(KbChunk::getAuditStatus, auditStatus);
        if (docId != null) {
            q.eq(KbChunk::getDocId, docId);
        }
        if (baseId != null) {
            q.eq(KbChunk::getBaseId, baseId);
        }
        if (categoryId != null && categoryId > 0) {
            q.eq(KbChunk::getCategoryId, categoryId);
        }
        if (categoryId != null && categoryId == 0) {
            q.isNull(KbChunk::getCategoryId);
        }
        return mapper.selectCount(q);
    }

    /** 0 待审核 / 1 通过 / 2 驳回；不传按通过处理 */
    private int checkAuditStatus(Integer auditStatus) {
        if (auditStatus == null) {
            return 1;
        }
        if (auditStatus < 0 || auditStatus > 2) {
            throw BizException.badRequest("审核状态只能是 0 待审核 / 1 通过 / 2 驳回");
        }
        return auditStatus;
    }

    private String clean(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        if (t.isEmpty()) {
            return null;
        }
        return t.length() > 300 ? t.substring(0, 300) : t;
    }

    // ---------------------------------------------------------------- 内部

    private List<KbChunkVO> toVOs(List<KbChunk> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Integer, String> catNames = new HashMap<>();
        for (KbCategory c : categoryMapper.selectList(null)) {
            catNames.put(c.getId(), c.getName());
        }
        List<KbChunkVO> out = new ArrayList<>(rows.size());
        for (KbChunk c : rows) {
            KbChunkVO v = new KbChunkVO();
            v.setId(c.getId());
            v.setDocId(c.getDocId());
            v.setBaseId(c.getBaseId());
            v.setSectionPath(c.getSectionPath());
            v.setCategoryId(c.getCategoryId());
            v.setCategoryName(c.getCategoryId() == null ? null : catNames.get(c.getCategoryId()));
            v.setTitle(c.getTitle());
            v.setChunkNo(c.getChunkNo());
            v.setContent(c.getContent());
            v.setCharCount(c.getCharCount());
            // token 数：算过就用存的值（精确），没算过就现算一次（可能是估算，界面带 ≈）
            EmbeddingTokenizer.TokenCount tc = c.getTokenCount() != null
                    ? new EmbeddingTokenizer.TokenCount(c.getTokenCount(), false)
                    : tokenizer.count(c.getContent());
            v.setTokenCount(tc.tokens());
            v.setTokenEstimated(tc.estimated());
            v.setMaxTokens(EmbeddingTokenizer.MAX_TOKENS);
            v.setEmbedStatus(c.getEmbedStatus() == null ? 0 : c.getEmbedStatus());
            v.setEmbedParts(c.getEmbedParts() == null ? 0 : c.getEmbedParts());
            v.setEmbedError(c.getEmbedError());
            v.setEmbeddedAt(c.getEmbeddedAt());
            v.setEmbedBy(c.getEmbedBy());
            v.setMatchHint(c.getMatchHint());
            v.setUploader(c.getUploader());
            v.setStatus(c.getStatus());
            // 老数据这一列可能是 null（加列之前就有），统一按待审核显示，前端不用到处判空
            v.setAuditStatus(c.getAuditStatus() == null ? 0 : c.getAuditStatus());
            v.setAuditBy(c.getAuditBy());
            v.setAuditAt(c.getAuditAt());
            v.setAuditRemark(c.getAuditRemark());
            v.setCreatedAt(c.getCreatedAt());
            v.setUpdatedBy(c.getUpdatedBy());
            v.setUpdatedAt(c.getUpdatedAt());
            out.add(v);
        }
        return out;
    }
}
