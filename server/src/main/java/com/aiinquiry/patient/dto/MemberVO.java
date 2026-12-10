package com.aiinquiry.patient.dto;

import lombok.Data;

import java.time.LocalDate;

/**
 * 问诊人档案出参。
 *
 * 比实体多三样：年龄、性别文字、是否本人。
 * 年龄由出生日期现算，不落库 —— 存下来的岁数过一年就是错的。
 */
@Data
public class MemberVO {

    private Integer id;

    private String relation;

    private String name;

    /** 1 男 / 2 女 */
    private Integer gender;

    /** 男 / 女，前端直接显示，不用再判一次 */
    private String genderText;

    private LocalDate birthday;

    /** 周岁，birthday 为空时为 null */
    private Integer age;

    private Integer heightCm;

    private String allergy;

    private String diseaseHistory;

    private String surgeryHistory;

    private String medicationHistory;

    private String drinking;

    private String smoking;

    private String familyHistory;

    private Boolean self;

    /** 档案完整度：姓名、性别、生日三项齐了才算能用，缺了要在前端提醒补 */
    private Boolean complete;
}
