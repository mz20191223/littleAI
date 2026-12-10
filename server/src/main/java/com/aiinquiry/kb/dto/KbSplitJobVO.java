package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Schema(description = "拆分任务出参：列表一行 / 详情带子文档")
public class KbSplitJobVO {

    private Long id;

    private String title;

    private String fileName;

    private Long fileSize;

    private String fileExt;

    @Schema(description = "全文正文字数")
    private Integer charCount;

    @Schema(description = "识别到几层标题")
    private Integer levelCount;

    @Schema(description = "当前用的切法：bookmark / style / font / numbering")
    private String strategy;

    @Schema(description = "按第几层标题拆")
    private Integer pickedLevel;

    @Schema(description = "该层识别出多少份候选")
    private Integer candidateCount;

    @Schema(description = "确认拆出多少份")
    private Integer docCount;

    @Schema(description = "0 待确认 / 1 已拆分 / 2 已作废 / 3 失败 / 4 正在生成")
    private Integer status;

    @Schema(description = "生成中的进度文字，如「正在识别表格 12/113」")
    private String progress;

    private String failReason;

    private String uploader;

    private LocalDateTime createdAt;

    @Schema(description = "确认拆分的人")
    private String confirmedBy;

    private LocalDateTime confirmedAt;

    private String updatedBy;

    private LocalDateTime updatedAt;

    @Schema(description = "每层标题的统计，给「换一层重扫」用")
    private List<LevelVO> levels;

    @Schema(description = "这份文档能用的几种切法，按建议程度排好序")
    private List<StrategyVO> strategies;

    @Schema(description = "版式体检结论，例「PDF 600 页 · 书签 126 条 3 级 · 正文 15.0pt」")
    private String signals;

    @Schema(description = "确认页要提示的问题")
    private List<String> warnings;

    @Schema(description = "子文档；列表接口不返回，详情才返回")
    private List<KbSplitDocVO> docs;

    @Data
    @Schema(description = "某一层标题的统计")
    public static class LevelVO {
        private Integer level;
        private Integer count;
        @Schema(description = "这一层里还有子标题的条目数")
        private Integer withChild;
        private Integer avgChars;
        @Schema(description = "这一层拆出来大约几份")
        private Integer docCount;
    }

    @Data
    @Schema(description = "一种切法的评估结果")
    public static class StrategyVO {
        @Schema(description = "bookmark / style / font / numbering")
        private String code;
        @Schema(description = "中文名，例「书签目录」")
        private String name;
        @Schema(description = "这条边界从哪来")
        private String basis;
        @Schema(description = "这份文档能不能用这种切法")
        private Boolean available;
        @Schema(description = "不能用时的原因")
        private String reason;
        @Schema(description = "按推荐层级会切出几份")
        private Integer count;
        private Integer avgChars;
        private Integer minChars;
        private Integer maxChars;
        @Schema(description = "多少正文落进了某个份里，0~1")
        private Double coverage;
        @Schema(description = "标题在原文找到落点的比例，0~1")
        private Double anchorRate;
        @Schema(description = "0~100，越大越值得用")
        private Integer score;
        private Integer level;
        private Integer maxLevel;
    }
}
