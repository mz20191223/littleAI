package com.aiinquiry.patient.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 问诊人档案：本人与家庭成员共用一张表，靠 relation 区分。
 *
 * 既往史拆成过敏/疾病/手术/用药四个字段，个人史拆饮酒/吸烟两个，
 * 不合成一个大文本框 —— 患者填的时候本来就是分开问的，合成一块以后，
 * 界面上那几行提示会连同答案一起被粘进去，也就没法再按项读取。
 */
@Data
@TableName("patient_member")
public class PatientMember {

    @TableId(type = IdType.AUTO)
    private Integer id;

    /** 归属账号 */
    private Integer userId;

    /** 成员关系：本人 / 父亲 / 母亲 / 配偶 / 子女 / 其他 */
    private String relation;

    private String name;

    /** 1 男 / 2 女 */
    private Integer gender;

    /** 出生日期，年龄由它算，不单独存「年龄」——隔一年就错 */
    private LocalDate birthday;

    /** 身高（厘米） */
    private Integer heightCm;

    /** 过敏史 */
    private String allergy;

    /** 疾病史 */
    private String diseaseHistory;

    /** 手术史 */
    private String surgeryHistory;

    /** 用药史 */
    private String medicationHistory;

    /** 饮酒史 */
    private String drinking;

    /** 吸烟史 */
    private String smoking;

    /** 家族疾病 */
    private String familyHistory;

    /** 1 表示这条就是本人，一个账号最多一条 */
    private Integer isSelf;

    /** 1 启用 / 0 停用 */
    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
