package com.aiinquiry.kb.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 表格保护：切片上限压到 450 以后，表格不能被从中间切开。
 *
 * <p>背景：markdown 表格每一行都以换行结尾，而换行本身就是候选切点，
 * 所以「450 字上限」和「表格完整」天然冲突。这个测试守的就是这条线 ——
 * 一旦有人把 {@code findCut} 里的表格判定去掉，这里立刻红。
 */
class KbSplitterTableTest {

    /** 造一张多行表，总字数约 580，横跨 450 这个上限位置 */
    private static String longTable(int rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("| 证型 | 主症 | 次症 | 舌脉 |\n");
        sb.append("| --- | --- | --- | --- |\n");
        for (int i = 1; i <= rows; i++) {
            sb.append("| 证型").append(i)
                    .append(" | 主症描述文字内容第").append(i).append("行")
                    .append(" | 次症描述文字第").append(i).append("行")
                    .append(" | 舌红苔薄脉浮数 |\n");
        }
        return sb.toString();
    }

    @Test
    @DisplayName("切点落在表格中间时，整张表留给同一片")
    void keepsLongTableInOnePiece() {
        String body = "感".repeat(90) + "。\n" + longTable(12) + "\n冒".repeat(30) + "。";
        List<String> pieces = KbSplitter.splitByLength(body, 450);

        String first = pieces.get(0);
        assertTrue(first.contains("| 证型 | 主症 | 次症 | 舌脉 |"), "第一片必须含表头");
        assertTrue(first.contains("| 证型12 |"), "表格最后一行也必须在第一片里，说明表没被切断");

        // 除第一片外，任何一片都不许以表格行开头 —— 那说明表被从中间劈开了
        for (int i = 1; i < pieces.size(); i++) {
            assertTrue(!pieces.get(i).stripLeading().startsWith("|"),
                    "第 " + (i + 1) + " 片以表格行开头，表格被切断了");
        }
    }

    @Test
    @DisplayName("表格前后都有句末标点时，仍在句末处正常切分")
    void stillCutsAtSentenceWhenTableFits() {
        String body = "感".repeat(300) + "。\n" + longTable(3) + "冒".repeat(200) + "。";
        List<String> pieces = KbSplitter.splitByLength(body, 450);

        assertTrue(pieces.size() >= 2, "总长超过上限，应该切成多片");
        for (String p : pieces) {
            if (p.contains("| 证型 |")) {
                assertTrue(p.contains("| 证型3 |"), "含表头的片必须含表尾");
            }
        }
    }

    @Test
    @DisplayName("没有表格时切分行为不变")
    void plainTextSplitsAsBefore() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            sb.append("这是第").append(i).append("句话，用来凑够长度。");
        }
        String body = sb.toString();
        List<String> pieces = KbSplitter.splitByLength(body, 450);

        assertTrue(pieces.size() > 1, "超长文本应被切开");
        for (String p : pieces) {
            assertTrue(KbSplitter.count(p) <= 450, "普通文本不该超过上限");
            assertTrue(p.endsWith("。"), "应在句号处切");
        }
        assertEquals(KbSplitter.count(body), pieces.stream().mapToInt(KbSplitter::count).sum(),
                "切开后总字数不能变，说明没有丢字");
    }
}
