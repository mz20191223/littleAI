package com.aiinquiry.kb.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.kb.dto.KbBaseVO;
import com.aiinquiry.kb.entity.KbBase;
import com.aiinquiry.kb.entity.KbChunk;
import com.aiinquiry.kb.mapper.KbBaseMapper;
import com.aiinquiry.kb.mapper.KbChunkMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 知识库（疾病库）管理。
 *
 * <p>核心方法是 {@link #findOrCreate}：切分时识别出一个病名，就来找库，没有就建。
 * 客户不需要先去建库再上传 —— 教材里有什么病，库里就有什么库。
 * 这也意味着「建库」不是一个人工动作，而是一个数据落地动作，所以不做重复校验以外的限制。
 */
@Service
@RequiredArgsConstructor
public class KbBaseService {

    private final KbBaseMapper baseMapper;
    private final KbChunkMapper chunkMapper;

    public List<KbBaseVO> list(String keyword, Integer status) {
        LambdaQueryWrapper<KbBase> q = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            q.like(KbBase::getName, keyword.trim());
        }
        if (status != null) {
            q.eq(KbBase::getStatus, status);
        }
        q.orderByAsc(KbBase::getSort).orderByAsc(KbBase::getId);
        List<KbBaseVO> out = new ArrayList<>();
        for (KbBase b : baseMapper.selectList(q)) {
            out.add(toVO(b));
        }
        return out;
    }

    /**
     * 按名字找库，没有就建。
     *
     * <p>并发上传同一本书时可能撞唯一键，这里不加重试：撞了说明另一个线程刚建好，
     * 再查一次就拿到了。加锁反而会在批量切分时变成串行。
     */
    @Transactional
    public KbBase findOrCreate(String name, String chapter) {
        String n = (name == null || name.isBlank()) ? "未分库" : name.trim();
        if (n.length() > 60) {
            n = n.substring(0, 60);
        }
        KbBase exist = byName(n);
        if (exist != null) {
            if (exist.getChapter() == null && StringUtils.hasText(chapter)) {
                exist.setChapter(chapter);
                baseMapper.updateById(exist);
            }
            return exist;
        }
        KbBase b = new KbBase();
        b.setName(n);
        b.setChapter(chapter);
        b.setDocCount(0);
        b.setChunkCount(0);
        b.setSort(0);
        b.setStatus(1);
        baseMapper.insert(b);
        return b;
    }

    public KbBase byName(String name) {
        return baseMapper.selectOne(new LambdaQueryWrapper<KbBase>()
                .eq(KbBase::getName, name).last("limit 1"));
    }

    /** 重算冗余统计。切片增删之后调一次，列表页就不用实时 count */
    public void recount(Integer baseId) {
        if (baseId == null) {
            return;
        }
        KbBase b = baseMapper.selectById(baseId);
        if (b == null) {
            return;
        }
        long chunks = chunkMapper.selectCount(new LambdaQueryWrapper<KbChunk>()
                .eq(KbChunk::getBaseId, baseId));
        long docs = chunkMapper.selectList(new LambdaQueryWrapper<KbChunk>()
                        .select(KbChunk::getDocId).eq(KbChunk::getBaseId, baseId))
                .stream().map(KbChunk::getDocId).distinct().count();
        b.setChunkCount((int) chunks);
        b.setDocCount((int) docs);
        baseMapper.updateById(b);
    }

    /** 停用/启用：停用后整库检索不到，但数据还在，误操作能一键恢复 */
    public void setStatus(Integer id, Integer status) {
        KbBase b = baseMapper.selectById(id);
        if (b == null) {
            throw BizException.badRequest("知识库不存在，可能已被删除");
        }
        b.setStatus(status == null || status == 0 ? 0 : 1);
        baseMapper.updateById(b);
    }

    /**
     * 删除库：库里有切片就不让删。
     *
     * <p>不级联删的理由和文档不同 —— 删文档时切片跟着删是对的（切片离了原文就没有溯源价值），
     * 但删库不一样：切片本身还挂在文档上，只是失去了「属于哪个病」这一层。
     * 强行删库会把它们变成孤儿，检索时既进不了任何库，又还占着位置。让人先清空，是让他知道代价。
     */
    @Transactional
    public void delete(Integer id) {
        KbBase b = baseMapper.selectById(id);
        if (b == null) {
            return;
        }
        long chunks = chunkMapper.selectCount(new LambdaQueryWrapper<KbChunk>()
                .eq(KbChunk::getBaseId, id));
        if (chunks > 0) {
            throw BizException.badRequest("「" + b.getName() + "」下还有 " + chunks
                    + " 条切片，先删除这些切片或把整库停用，再删库");
        }
        baseMapper.deleteById(id);
    }

    private KbBaseVO toVO(KbBase b) {
        KbBaseVO v = new KbBaseVO();
        v.setId(b.getId());
        v.setName(b.getName());
        v.setDiseaseCode(b.getDiseaseCode());
        v.setChapter(b.getChapter());
        v.setRemark(b.getRemark());
        v.setChunkCount(b.getChunkCount());
        v.setDocCount(b.getDocCount());
        v.setSort(b.getSort());
        v.setStatus(b.getStatus());
        v.setCreatedAt(b.getCreatedAt());
        return v;
    }
}
