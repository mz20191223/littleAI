package com.aiinquiry.intent.service;

import com.aiinquiry.agent.service.AgentService;
import com.aiinquiry.common.BizException;
import com.aiinquiry.common.PageVO;
import com.aiinquiry.intent.dto.IntentSaveRequest;
import com.aiinquiry.intent.dto.IntentVO;
import com.aiinquiry.intent.entity.Intent;
import com.aiinquiry.intent.mapper.IntentMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class IntentService {

    private final IntentMapper mapper;
    private final AgentService agentService;

    /** 一级意图的 parentId 固定为 0，不用 NULL（唯一索引对 NULL 不生效） */
    private static final int ROOT = 0;
    private static final int LEVEL_1 = 1;
    private static final int LEVEL_2 = 2;

    // ---------------------------------------------------------------- 查询

    public PageVO<IntentVO> list(String keyword, Integer level, Integer status, Integer page, Integer size) {
        LambdaQueryWrapper<Intent> q = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            q.and(w -> w.like(Intent::getName, kw).or().like(Intent::getRemark, kw));
        }
        if (level != null) {
            q.eq(Intent::getLevel, level);
        }
        if (status != null) {
            q.eq(Intent::getStatus, status);
        }
        q.orderByAsc(Intent::getSort).orderByAsc(Intent::getId);

        long total;
        List<Intent> rows;
        if (size != null && size > 0) {
            total = mapper.selectCount(q);
            rows = total == 0 ? List.of() : mapper.selectList(q.last(PageVO.limit(page, size)));
        } else {
            rows = mapper.selectList(q);
            total = rows.size();
        }
        Map<Integer, String> level1Names = level1NameMap();
        List<IntentVO> out = new ArrayList<>(rows.size());
        for (Intent row : rows) {
            out.add(toVO(row, level1Names));
        }
        return PageVO.of(total, out);
    }

    public List<IntentVO> tree() {
        LambdaQueryWrapper<Intent> q = new LambdaQueryWrapper<>();
        q.orderByAsc(Intent::getSort).orderByAsc(Intent::getId);
        List<Intent> rows = mapper.selectList(q);

        Map<Integer, IntentVO> level1 = new LinkedHashMap<>();
        for (Intent row : rows) {
            if (row.getLevel() != null && row.getLevel() == LEVEL_1) {
                IntentVO vo = toVO(row, Map.of());
                vo.setChildren(new ArrayList<>());
                vo.setPath(vo.getName());
                level1.put(row.getId(), vo);
            }
        }
        for (Intent row : rows) {
            if (row.getLevel() != null && row.getLevel() == LEVEL_2) {
                IntentVO parent = level1.get(row.getParentId());
                if (parent != null) {
                    IntentVO vo = toVO(row, Map.of(row.getParentId(), parent.getName()));
                    parent.getChildren().add(vo);
                }
            }
        }
        return new ArrayList<>(level1.values());
    }

    // ---------------------------------------------------------------- 写操作

    @Transactional
    public IntentVO create(IntentSaveRequest req) {
        String name = normalizeName(req.getName());
        int parentId = req.getParentId() == null ? ROOT : req.getParentId();
        int level = resolveLevel(parentId);
        checkDuplicate(parentId, name, null);

        Intent e = new Intent();
        e.setParentId(parentId);
        e.setLevel(level);
        e.setName(name);
        e.setCode(nullToEmpty(req.getCode()));
        e.setRemark(nullToEmpty(req.getRemark()));
        e.setSort(req.getSort() == null ? 0 : req.getSort());
        e.setStatus(req.getStatus() == null ? 1 : req.getStatus());
        LocalDateTime now = LocalDateTime.now();
        e.setCreatedAt(now);
        e.setUpdatedAt(now);

        try {
            mapper.insert(e);
        } catch (DuplicateKeyException ex) {
            // 并发下唯一索引兜底
            throw BizException.conflict("同一上级下已有同名意图：" + name);
        }
        return toVO(e, level1NameMap());
    }

    @Transactional
    public IntentVO update(Integer id, IntentSaveRequest req) {
        Intent e = mapper.selectById(id);
        if (e == null) {
            throw BizException.notFound("意图不存在：id=" + id);
        }

        // parentId 不传 = 保持原上级；传 0 = 提升为一级
        int parentId = req.getParentId() == null ? e.getParentId() : req.getParentId();
        int level = resolveLevel(parentId);
        String name = normalizeName(req.getName());
        checkDuplicate(parentId, name, id);

        e.setParentId(parentId);
        e.setLevel(level);
        e.setName(name);
        if (req.getCode() != null) {
            e.setCode(req.getCode());
        }
        if (req.getRemark() != null) {
            e.setRemark(req.getRemark());
        }
        if (req.getSort() != null) {
            e.setSort(req.getSort());
        }
        if (req.getStatus() != null) {
            e.setStatus(req.getStatus());
        }
        e.setUpdatedAt(LocalDateTime.now());

        try {
            mapper.updateById(e);
        } catch (DuplicateKeyException ex) {
            throw BizException.conflict("同一上级下已有同名意图：" + name);
        }
        return toVO(e, level1NameMap());
    }

    @Transactional
    public void delete(Integer id) {
        Intent e = mapper.selectById(id);
        if (e == null) {
            throw BizException.notFound("意图不存在：id=" + id);
        }
        Long childCount = mapper.selectCount(
                new LambdaQueryWrapper<Intent>().eq(Intent::getParentId, id));
        if (childCount != null && childCount > 0) {
            throw BizException.conflict(
                    "该意图下还有 " + childCount + " 个二级意图，请先删除或移走它们");
        }
        // 二级意图如果配过工作流，连它一起清掉
        if (e.getLevel() != null && e.getLevel() == LEVEL_2) {
            agentService.removeByIntent(id);
        }
        mapper.deleteById(id);
    }

    // ---------------------------------------------------------------- 内部

    private int resolveLevel(int parentId) {
        if (parentId == ROOT) {
            return LEVEL_1;
        }
        Intent parent = mapper.selectById(parentId);
        if (parent == null) {
            throw BizException.badRequest("上级意图不存在：id=" + parentId);
        }
        if (parent.getLevel() == null || parent.getLevel() != LEVEL_1) {
            throw BizException.badRequest("只支持两级意图，二级意图不能再挂下级");
        }
        return LEVEL_2;
    }

    private void checkDuplicate(int parentId, String name, Integer excludeId) {
        LambdaQueryWrapper<Intent> q = new LambdaQueryWrapper<Intent>()
                .eq(Intent::getParentId, parentId)
                .eq(Intent::getName, name);
        if (excludeId != null) {
            q.ne(Intent::getId, excludeId);
        }
        Long n = mapper.selectCount(q);
        if (n != null && n > 0) {
            throw BizException.conflict("同一上级下已有同名意图：" + name);
        }
    }

    private Map<Integer, String> level1NameMap() {
        LambdaQueryWrapper<Intent> q = new LambdaQueryWrapper<Intent>()
                .eq(Intent::getLevel, LEVEL_1);
        Map<Integer, String> m = new LinkedHashMap<>();
        for (Intent e : mapper.selectList(q)) {
            m.put(e.getId(), e.getName());
        }
        return m;
    }

    private IntentVO toVO(Intent e, Map<Integer, String> level1Names) {
        IntentVO vo = new IntentVO();
        vo.setId(e.getId());
        vo.setParentId(e.getParentId());
        vo.setLevel(e.getLevel());
        vo.setName(e.getName());
        vo.setCode(e.getCode());
        vo.setRemark(e.getRemark());
        vo.setSort(e.getSort());
        vo.setStatus(e.getStatus());
        vo.setCreatedAt(e.getCreatedAt());
        vo.setUpdatedAt(e.getUpdatedAt());
        if (e.getLevel() != null && e.getLevel() == LEVEL_2) {
            String pn = level1Names.get(e.getParentId());
            vo.setParentName(pn);
            vo.setPath(pn == null ? e.getName() : pn + " / " + e.getName());
        } else {
            vo.setPath(e.getName());
        }
        return vo;
    }

    /** 去首尾空白，中间连续空白压成一个 */
    private String normalizeName(String name) {
        if (name == null) {
            throw BizException.badRequest("意图名称不能为空");
        }
        String s = name.replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) {
            throw BizException.badRequest("意图名称不能为空");
        }
        if (s.length() > 50) {
            throw BizException.badRequest("意图名称最长 50 字");
        }
        return s;
    }

    private String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
