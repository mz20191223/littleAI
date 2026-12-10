package com.aiinquiry.symptom.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 症状：证候规则里引用的标准症状，如「头痛」。
 */
@Data
@TableName("symptom")
public class Symptom {

    @TableId(type = IdType.AUTO)
    private Integer id;

    /** 症状ID，如 S001 */
    private String code;

    /** 标准症状名 */
    private String name;

    /** 修饰标签，形如 部位:四肢/手足|程度:轻微/剧烈 */
    private String modifiers;

    /** 口语别名，英文逗号分隔 */
    private String oral;

    /** 错别字库，英文逗号分隔 */
    private String typo;

    /**
     * 适用性别：0 不限 / 1 仅男 / 2 仅女。
     *
     * 月经、白带、乳房胀痛这一批挂 2。男性患者说「胸口发胀」时，
     * 口语别称「胸胀」曾被间隔匹配成乳房胀痛 —— 加了这道闸，这类误配直接不采。
     */
    private Integer gender;

    private Integer sort;

    /** 1 启用 / 0 停用 */
    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
