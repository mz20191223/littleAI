package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 上传解析结果：还没入库，先让人看一眼「会切成什么样」。
 *
 * <p>为什么要这一步：文件一上传就落库，切歪了只能删了重来；先出预览，
 * 勾错了换个勾选就行，不用重新传文件。
 *
 * <p>为什么按「疾病 → 知识类型」两级分组：一本教材有多个病，人看预览时
 * 第一眼要确认的是「这几个病是不是都认出来了」，第二眼才看「头痛里切了几片」。
 * 只按类型汇总的话，看不出哪个病没切到。
 */
@Data
@Schema(description = "文档解析预览：切之前先看效果")
public class KbParseVO {

    @Schema(description = "文档ID，提交切片时带回来")
    private Long docId;

    private String title;

    private String fileName;

    private String fileExt;

    @Schema(description = "解析出的正文字数（去空白）")
    private Integer charCount;

    @Schema(description = "正文开头一段，用于确认「传没传错文件」")
    private String previewText;

    @Schema(description = "识别出的疾病数")
    private Integer diseaseCount;

    @Schema(description = "按疾病分组的预演：每个病切成什么样")
    private List<DiseaseGroup> diseases = new ArrayList<>();

    @Schema(description = "按知识类型汇总（不分疾病）")
    private List<Group> groups = new ArrayList<>();

    @Schema(description = "需要人注意的问题")
    private List<String> warnings = new ArrayList<>();

    @Data
    @Schema(description = "一个疾病下的预演结果")
    public static class DiseaseGroup {

        @Schema(description = "病名；空表示没识别出疾病标题")
        private String disease;

        @Schema(description = "所属章节，如「第三章 脑系病证」")
        private String chapter;

        @Schema(description = "这个病切出多少片")
        private Integer count;

        @Schema(description = "这个病的总字数")
        private Integer chars;

        @Schema(description = "这个病下按知识类型的分布")
        private List<Group> groups = new ArrayList<>();

        @Schema(description = "这个病的前几片开头")
        private List<String> samples = new ArrayList<>();
    }

    @Data
    @Schema(description = "一个知识类型下的预演结果")
    public static class Group {

        private Integer categoryId;

        private String categoryName;

        @Schema(description = "这个类型切出多少片")
        private Integer count;

        @Schema(description = "这个类型的总字数")
        private Integer chars;

        @Schema(description = "前几片的开头，用来看切点对不对")
        private List<String> samples = new ArrayList<>();
    }
}
