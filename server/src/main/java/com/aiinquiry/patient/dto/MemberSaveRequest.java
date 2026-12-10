package com.aiinquiry.patient.dto;

import lombok.Data;

import java.time.LocalDate;

/**
 * 新增 / 修改问诊人。整份档案一起提交，不做部分更新 ——
 * 表单本来就是整张填完再保存，缺哪个字段就存空，不会「没传 = 不改」。
 */
@Data
public class MemberSaveRequest {

    /** 归属账号，新增时必填；修改时忽略，以库里那行为准 */
    private Integer userId;

    /** 成员关系：本人 / 父亲 / 母亲 / 配偶 / 子女 / 其他 */
    private String relation;

    private String name;

    /** 1 男 / 2 女 */
    private Integer gender;

    private LocalDate birthday;

    private Integer heightCm;

    private String allergy;

    private String diseaseHistory;

    private String surgeryHistory;

    private String medicationHistory;

    private String drinking;

    private String smoking;

    private String familyHistory;
}
