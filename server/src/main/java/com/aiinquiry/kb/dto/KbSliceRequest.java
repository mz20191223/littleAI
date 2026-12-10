package com.aiinquiry.kb.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 确认切片的请求。
 *
 * <p><b>为什么不把每一片的分类都传上来</b>：一份子文档切出几十片，
 * 逐片回传既大又容易和预览时算出的清单错位。页面上改的是「组」，
 * 所以这里也只传组，服务端按 key 把结果落到该组每一片上。
 */
@Data
@Schema(description = "确认切片")
public class KbSliceRequest {

    @Schema(description = "切片方式：heading / numbering / paragraph / fixed；不传用推荐的那个")
    private String method;

    @Schema(description = "单片上限字数；不传 800")
    private Integer maxChars;

    @Schema(description = "相邻片重叠字数；不传 0")
    private Integer overlap;

    @Schema(description = "归属知识库 id；传了就用它，不传按 baseName 找同名库或新建")
    private Integer baseId;

    @Schema(description = "知识库名；baseId 为空时按它新建（或复用同名）")
    private String baseName;

    @Schema(description = "每一组的归类处置；没传的组按自动判定结果落库")
    private List<Assign> assigns;

    /**
     * 一组的处置。三种走法互斥：
     * 关联已有（categoryId）/ 新建（newCategoryName）/ 不入库（skip）。
     */
    @Data
    @Schema(description = "一组的归类处置")
    public static class Assign {

        @Schema(description = "组的稳定标识，即预览里返回的 key")
        private String key;

        @Schema(description = "关联已有的分类 id")
        private Integer categoryId;

        @Schema(description = "以这个标题新建一个分类")
        private String newCategoryName;

        @Schema(description = "true = 这组不要，不入库")
        private Boolean skip;
    }
}
