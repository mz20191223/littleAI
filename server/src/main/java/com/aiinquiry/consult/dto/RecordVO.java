package com.aiinquiry.consult.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 问诊记录列表行。
 *
 * 刻意不带整段对话和链路 JSON —— 列表一页二十条，每条几十 KB，
 * 光为了显示「问的什么、判成什么」就把几兆数据拖到前端不值得。
 * 要看回放和溯源点进去取详情。
 */
@Data
@Schema(description = "问诊记录列表行")
public class RecordVO {

    private Long id;

    private String sessionId;

    private Integer userId;

    private Integer memberId;

    @Schema(description = "姓名快照")
    private String memberName;

    @Schema(description = "关系快照")
    private String memberRelation;

    @Schema(description = "患者第一句原话")
    private String chiefText;

    @Schema(description = "落到的症状名")
    private String chiefSymptom;

    private Integer rounds;

    @Schema(description = "为什么停：缺口清零 / 轮次用尽 / 红旗中断")
    private String stopReason;

    private Boolean done;

    private String syndromeName;

    @Schema(description = "确定 / 倾向 / 候选 / 信息不足")
    private String certainty;

    private String department;

    @Schema(description = "进行中 / 已完成 / 患者重来")
    private String status;

    @Schema(description = "工作流走了几步，列表上标一下，点进去看细节")
    private Integer traceCount;

    @Schema(description = "这次问诊消耗的 token 合计（服务商报的数，0 = 没报）")
    private Integer tokens;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
