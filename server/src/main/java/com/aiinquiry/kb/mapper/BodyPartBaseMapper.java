package com.aiinquiry.kb.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 部位锚点 → 关联病。表由 {@code db/gen/body_part_base.py} 从教材正文统计生成。
 *
 * <p>为什么不是运行时现算：教材讲足用「足」，患者说「脚」，拿患者原话去正文里搜
 * 一个病都搜不到；而拿「足」去搜，464 次里大半是「足以」「不足」「足三里」，
 * 反而把范围放大。所以这张表只能离线按教材实际用词统计、人工可核。
 */
@Mapper
public interface BodyPartBaseMapper {

    /** 该部位关联的病，按正文提及次数降序 */
    @Select("SELECT base_id FROM body_part_base WHERE part_name = #{part} ORDER BY hits DESC")
    List<Long> baseIds(@Param("part") String part);
}
