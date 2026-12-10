package com.aiinquiry.kb.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.common.PageVO;
import com.aiinquiry.kb.dto.KbCategorySaveRequest;
import com.aiinquiry.kb.dto.KbCategoryVO;
import com.aiinquiry.kb.entity.KbCategory;
import com.aiinquiry.kb.entity.KbChunk;
import com.aiinquiry.kb.mapper.KbCategoryMapper;
import com.aiinquiry.kb.mapper.KbChunkMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 知识分类。
 *
 * <p>分类上的 {@code regex} 不是装饰：切片时整篇正文靠它断开。所以保存前一定要试编译 ——
 * 一条写错的正则如果不拦住，会在切片那一刻静默降级成「按分类名匹配」，
 * 切出来一片未分类，用户只会觉得「这系统切得不准」。
 */
@Service
@RequiredArgsConstructor
public class KbCategoryService {

    private final KbCategoryMapper mapper;
    private final KbChunkMapper chunkMapper;

    // ---------------------------------------------------------------- 查询

    public PageVO<KbCategoryVO> list(String keyword, Integer status) {
        LambdaQueryWrapper<KbCategory> q = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            q.and(w -> w.like(KbCategory::getName, kw).or().like(KbCategory::getCode, kw));
        }
        if (status != null) {
            q.eq(KbCategory::getStatus, status);
        }
        q.orderByAsc(KbCategory::getSort).orderByAsc(KbCategory::getId);

        List<KbCategory> rows = mapper.selectList(q);
        Map<Integer, Long> counts = chunkCounts();
        List<KbCategoryVO> vos = new ArrayList<>(rows.size());
        for (KbCategory c : rows) {
            vos.add(toVO(c, counts.getOrDefault(c.getId(), 0L)));
        }
        return PageVO.all(vos);
    }

    /** 下拉用：只给启用的，只给 id + 名字 */
    public List<KbCategoryVO> options() {
        List<KbCategory> rows = mapper.selectList(new LambdaQueryWrapper<KbCategory>()
                .eq(KbCategory::getStatus, 1)
                .orderByAsc(KbCategory::getSort)
                .orderByAsc(KbCategory::getId));
        List<KbCategoryVO> out = new ArrayList<>(rows.size());
        for (KbCategory c : rows) {
            KbCategoryVO v = new KbCategoryVO();
            v.setId(c.getId());
            v.setName(c.getName());
            v.setCode(c.getCode());
            v.setRegex(c.getRegex());
            out.add(v);
        }
        return out;
    }

    /** 切片时用：拿实体，不要 VO */
    public List<KbCategory> activeByIds(List<Integer> ids) {
        LambdaQueryWrapper<KbCategory> q = new LambdaQueryWrapper<KbCategory>()
                .eq(KbCategory::getStatus, 1)
                .orderByAsc(KbCategory::getSort)
                .orderByAsc(KbCategory::getId);
        if (ids != null && !ids.isEmpty()) {
            q.in(KbCategory::getId, ids);
        }
        return mapper.selectList(q);
    }

    // ---------------------------------------------------------------- 写入

    @Transactional
    public KbCategoryVO create(KbCategorySaveRequest req) {
        String name = req.getName().trim();
        ensureNameFree(name, null);

        KbCategory c = new KbCategory();
        c.setName(name);
        c.setCode(StringUtils.hasText(req.getCode()) ? req.getCode().trim() : "tmp_" + System.nanoTime());
        c.setRegex(normalizeRegex(req.getRegex()));
        c.setRemark(req.getRemark());
        c.setSort(req.getSort() == null ? 100 : req.getSort());
        c.setStatus(req.getStatus() == null ? 1 : req.getStatus());

        try {
            mapper.insert(c);
        } catch (DuplicateKeyException e) {
            throw BizException.badRequest("编码「" + c.getCode() + "」已被占用，换一个");
        }

        // 编码留空时用主键补一个稳定的：cat_12 这种比随机串好认，也不会因为改名而变
        if (c.getCode().startsWith("tmp_")) {
            c.setCode("cat_" + c.getId());
            mapper.updateById(c);
        }
        return toVO(c, 0L);
    }

    @Transactional
    public KbCategoryVO update(Integer id, KbCategorySaveRequest req) {
        KbCategory c = mapper.selectById(id);
        if (c == null) {
            throw BizException.badRequest("分类不存在，可能已被删除");
        }
        String name = req.getName().trim();
        ensureNameFree(name, id);

        c.setName(name);
        if (StringUtils.hasText(req.getCode())) {
            c.setCode(req.getCode().trim());
        }
        c.setRegex(normalizeRegex(req.getRegex()));
        c.setRemark(req.getRemark());
        if (req.getSort() != null) {
            c.setSort(req.getSort());
        }
        if (req.getStatus() != null) {
            c.setStatus(req.getStatus());
        }
        try {
            mapper.updateById(c);
        } catch (DuplicateKeyException e) {
            throw BizException.badRequest("编码「" + c.getCode() + "」已被占用，换一个");
        }
        return toVO(c, chunkCounts().getOrDefault(id, 0L));
    }

    /**
     * 删除分类。已经有切片挂着就不让删 —— 删了那些切片会变成孤儿，
     * 列表上看是一片空白，比「删不掉」更让人困惑。
     */
    @Transactional
    public void delete(Integer id) {
        KbCategory c = mapper.selectById(id);
        if (c == null) {
            return;
        }
        // 内置类型的 code 被引擎按名取用（辨证取 syndrome_manifestation、鉴别取 differential…），
        // 删掉不会报错，只会让对应环节静默失效，所以直接拒。
        if (c.getBuiltin() != null && c.getBuiltin() == 1) {
            throw BizException.badRequest("「" + c.getName() + "」是内置知识类型，不能删除。"
                    + "它被问诊流程按编码取用，删了对应环节会静默失效。不想用就把它停用");
        }
        Long used = chunkMapper.selectCount(new LambdaQueryWrapper<KbChunk>().eq(KbChunk::getCategoryId, id));
        if (used != null && used > 0) {
            throw BizException.badRequest("「" + c.getName() + "」下还有 " + used
                    + " 条切片，先把切片删掉或改归到别的分类再删分类");
        }
        mapper.deleteById(id);
    }

    // ---------------------------------------------------------------- 内部

    private void ensureNameFree(String name, Integer excludeId) {
        LambdaQueryWrapper<KbCategory> q = new LambdaQueryWrapper<KbCategory>().eq(KbCategory::getName, name);
        if (excludeId != null) {
            q.ne(KbCategory::getId, excludeId);
        }
        if (mapper.selectCount(q) > 0) {
            throw BizException.badRequest("已经有叫「" + name + "」的分类了");
        }
    }

    /** 正则存之前先试编译；空串归一成 null，避免「有值但是空」导致每次都编译失败 */
    private String normalizeRegex(String regex) {
        if (!StringUtils.hasText(regex)) {
            return null;
        }
        String r = regex.trim();
        try {
            Pattern.compile(r, Pattern.MULTILINE);
        } catch (PatternSyntaxException e) {
            throw BizException.badRequest("正则写错了：" + e.getDescription()
                    + "（第 " + e.getIndex() + " 个字符附近）。改好再保存，否则切片时会把整篇退回按分类名匹配");
        }
        return r;
    }

    private Map<Integer, Long> chunkCounts() {
        Map<Integer, Long> map = new HashMap<>();
        for (Map<String, Object> row : chunkMapper.countByCategory()) {
            Object id = row.get("categoryId");
            Object cnt = row.get("cnt");
            if (id instanceof Number n && cnt instanceof Number c) {
                map.put(n.intValue(), c.longValue());
            }
        }
        return map;
    }

    private KbCategoryVO toVO(KbCategory c, long chunkCount) {
        KbCategoryVO v = new KbCategoryVO();
        v.setId(c.getId());
        v.setName(c.getName());
        v.setCode(c.getCode());
        v.setRegex(c.getRegex());
        v.setRemark(c.getRemark());
        v.setSort(c.getSort());
        v.setStatus(c.getStatus());
        v.setChunkCount(chunkCount);
        v.setCreatedAt(c.getCreatedAt());
        v.setRegexValid(isValid(c.getRegex()));
        return v;
    }

    private Boolean isValid(String regex) {
        if (!StringUtils.hasText(regex)) {
            return null;   // 没填 = 用分类名兜底，不算错
        }
        try {
            Pattern.compile(regex, Pattern.MULTILINE);
            return true;
        } catch (PatternSyntaxException e) {
            return false;
        }
    }
}
