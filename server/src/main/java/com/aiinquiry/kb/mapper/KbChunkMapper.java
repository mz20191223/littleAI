package com.aiinquiry.kb.mapper;

import com.aiinquiry.kb.entity.KbChunk;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface KbChunkMapper extends BaseMapper<KbChunk> {

    /** 每个分类各有多少片（含停用的，列表上要显示总数） */
    @Select("SELECT category_id AS categoryId, COUNT(*) AS cnt FROM kb_chunk GROUP BY category_id")
    List<Map<String, Object>> countByCategory();

    /** 按文档清片：重切时先删后插，避免新旧混在一起 */
    @Select("SELECT * FROM kb_chunk WHERE doc_id = #{docId} ORDER BY chunk_no")
    List<KbChunk> listByDoc(@Param("docId") Long docId);

    /**
     * 某个词在哪些疾病的指定分类切片正文里出现过。
     *
     * <p>新流程用它做「症状 → 病」的反查索引：患者说「流涕」，先找出诊断段里
     * 写了「流涕」的所有病，再按 picked 里全部症状取交集。
     *
     * <p>分类由调用方传 id 进来，不在 SQL 里写死 code —— 各环境分类 code 不一致
     * （{@code cat_11} / {@code diagnosis} 都有），写死会一个病都查不到。
     * 调用方只传「诊断 + 概述」两类的 id，不传鉴别段：鉴别段里提到别的病名是常事
     * （「与鼻渊鉴别」），拿它建索引会把无关的病拉进来。
     */
    @Select("<script>"
            + "SELECT DISTINCT c.base_id FROM kb_chunk c"
            + " WHERE c.status = 1 AND c.audit_status = 1 AND c.base_id IS NOT NULL"
            + "   AND c.category_id IN "
            + "<foreach collection='catIds' item='cid' open='(' separator=',' close=')'>#{cid}</foreach>"
            + "   AND c.content LIKE CONCAT('%', #{kw}, '%')"
            + "</script>")
    List<Integer> findBaseIdsByKeyword(@Param("kw") String kw, @Param("catIds") List<Integer> catIds);

    /**
     * 和上面同一个条件，但把正文一起带回来。
     *
     * <p>反查病需要知道这个词出现在什么句式里：教材写「腰酸膝软」有两种位置 ——
     * 主症句（「腰部多隐痛或酸痛」）和兼症句（「常有性欲下降……腰酸膝软……等症」）。
     * 后者只能说明这个病捎带会伴随，拿来当进候选的凭据，就会把阳痿这类病
     * 拉到「我腰有点酸」的鉴别屏里。
     *
     * <p>只取这两类切片：概述和诊断。一篇几百字，几十条一次查完，代价可以接受。
     */
    @Select("<script>"
            + "SELECT * FROM kb_chunk c"
            + " WHERE c.status = 1 AND c.audit_status = 1 AND c.base_id IS NOT NULL"
            + "   AND c.category_id IN "
            + "<foreach collection='catIds' item='cid' open='(' separator=',' close=')'>#{cid}</foreach>"
            + "   AND c.content LIKE CONCAT('%', #{kw}, '%')"
            + "</script>")
    List<KbChunk> findChunksByKeyword(@Param("kw") String kw, @Param("catIds") List<Integer> catIds);
}
