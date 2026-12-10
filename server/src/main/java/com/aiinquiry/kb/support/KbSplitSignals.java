package com.aiinquiry.kb.support;

import java.util.List;

/**
 * 一份文档「能被怎么拆」的体检结果。
 *
 * <p>拆分的边界有好几种来源：书签、Word 标题样式、字号层级、编号模式。
 * 每种来源能不能用、用了会切出什么，取决于这份文档自己的版式。
 * 所以先量一遍，再决定推荐哪一种 —— 而不是像原来那样默认「PDF 就走书签」，
 * 一本没有书签的 PDF 撞上去就只能报错。
 *
 * <p>这里只记录「量到了什么」，不做判断；判断在 {@link KbSplitPlanner}。
 */
public record KbSplitSignals(

        /** docx / pdf */
        String ext,

        int pageCount,

        /** 正文字数 */
        int chars,

        int imageCount,

        /** 书签条数与最大层级；没有书签都是 0 */
        int bookmarkCount,
        int bookmarkLevels,

        /** Word 里识别到的标题层数；PDF 恒为 0 */
        int styleLevels,

        /** 正文有几种左边界（续行 + 首行缩进 通常两档） */
        int indentTiers,

        /** 字号档位，按字符数降序。tier.body = 这一档是不是正文 */
        List<Tier> sizeTiers,

        /** 编号模式探测结果，例「第X章 12 条 / 第X节 54 条」；一条都没有就是空串 */
        String numberingNote,

        /** 给页面看的一行结论，例「PDF 600 页 · 书签 126 条 3 级 · 正文 15.0pt」 */
        String note) {

    /** 一档字号 */
    public record Tier(float size, int lines, boolean body) {
    }
}
