package com.aiinquiry.kb.support;

import java.util.List;

/**
 * 一种「切法」：边界从哪来、能切出几份、值不值得用。
 *
 * <p>页面上把几种切法并排放，各带一份量化结果，由人来选 ——
 * 不给选择题、只给唯一答案的话，换一本版式不同的书就会崩。
 *
 * <p>score 只由客观数字算出来（份数、单份字数、均匀度、覆盖率、落位率），
 * 不掺模型判断：出了问题必须能追到「哪个数字让系统这么推荐的」。
 */
public record KbSplitStrategy(

        /** bookmark / style / font / numbering */
        String code,

        /** 中文名，例「书签目录」 */
        String name,

        /** 一句话说明这条边界是从哪来的 */
        String basis,

        /** 这份文档能不能用这种切法 */
        boolean available,

        /** 不能用时说明原因；能用时为空 */
        String reason,

        int count,
        int avgChars,
        int minChars,
        int maxChars,

        /** 有多少正文落进了某个份里（0~1），漏在前言/封面里的不算 */
        double coverage,

        /** 标题在原文里找到落点的比例（0~1）。书签策略才有意义，其余恒为 1 */
        double anchorRate,

        /** 0~100，越大越值得用 */
        int score,

        /** 这条策略推荐的层级 */
        int level,

        /** 这条策略最多有几层可选 */
        int maxLevel,

        /** 各层统计，页面上的「按第几层拆」按钮用它 */
        List<KbOutline.LevelStat> levels) {

    public static KbSplitStrategy unavailable(String code, String name, String basis, String reason) {
        return new KbSplitStrategy(code, name, basis, false, reason,
                0, 0, 0, 0, 0, 0, 0, 0, 0, List.of());
    }
}
