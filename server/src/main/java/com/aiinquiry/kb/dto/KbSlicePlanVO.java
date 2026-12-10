package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 「点子文档上的切片按钮」要的那一屏数据：体检结论、五种切法的可用性、按组聚合的预览。
 *
 * <p>一次返回全部，是因为这一屏的每一块都来自同一次解析 ——
 * 拆成几个接口各解析一遍，用户改个下拉就要等好几秒。
 */
@Data
@Schema(description = "切片预览：体检 + 推荐 + 分组清单")
public class KbSlicePlanVO {

    private Long docId;

    private String docTitle;

    @Schema(description = "正文总字数")
    private Integer charCount;

    @Schema(description = "体检明细，如「正文 6614 字 · 栏目/条目 22 个 · 自然段 92 个」")
    private String signals;

    @Schema(description = "诊断结论一句话：检测到什么 → 推荐哪个 → 预计几片")
    private String diagnosis;

    @Schema(description = "五种切法")
    private List<MethodVO> methods;

    @Schema(description = "建议用的那个 code")
    private String pickedMethod;

    @Schema(description = "当前生效的 code（= 用户选的那个，或建议的那个）")
    private String method;

    @Schema(description = "当前方式切出来几片")
    private Integer totalSlices;

    @Schema(description = "默认归属的知识库 id；没有同名库时为空，按 baseName 新建")
    private Integer baseId;

    @Schema(description = "建议归属的知识库名，默认取子文档标题")
    private String baseName;

    @Schema(description = "可选的知识库")
    private List<BaseVO> bases;

    @Schema(description = "按标题路径聚合的清单；页面上一个组一行")
    private List<GroupVO> groups;

    @Schema(description = "切片参数：单片上限字数")
    private Integer maxChars;

    @Schema(description = "切片参数：相邻片重叠字数")
    private Integer overlap;

    private List<String> warnings;

    @Data
    @Schema(description = "一种切法")
    public static class MethodVO {
        private String code;
        private String name;
        private String basis;
        @Schema(description = "不可用时为 false，界面上置灰但不隐藏")
        private Boolean available;
        @Schema(description = "不可用的原因")
        private String reason;
        @Schema(description = "这种切法会切出几片")
        private Integer sliceCount;
        private Integer avgChars;
        @Schema(description = "是不是当前生效的那个")
        private Boolean picked;
    }

    @Data
    @Schema(description = "可选知识库")
    public static class BaseVO {
        private Integer id;
        private String name;
        private Integer chunkCount;
    }

    @Data
    @Schema(description = "一组：同一标题下的若干片，分类整组改")
    public static class GroupVO {
        @Schema(description = "稳定标识，提交时按它回传归类结果")
        private String key;
        private String title;
        private String path;
        private Integer sliceCount;
        private Integer charCount;
        @Schema(description = "自动判出的分类 id；空 = 未匹配")
        private Integer categoryId;
        private String categoryName;
        @Schema(description = "exact / same / keyword / name；空 = 未匹配")
        private String matchType;
        @Schema(description = "组内每一片")
        private List<SliceVO> slices;
    }

    @Data
    @Schema(description = "一片")
    public static class SliceVO {
        private Integer no;
        private Integer charCount;
        @Schema(description = "开头一段，用来判断切得对不对")
        private String preview;
        @Schema(description = "整片正文；预览只截开头 120 字，这里给全的，供人点开核对归属")
        private String content;
    }
}
