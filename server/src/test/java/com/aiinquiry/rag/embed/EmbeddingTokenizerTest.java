package com.aiinquiry.rag.embed;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分词器验证：真实 tokenizer 能加载、token 数与字数不是一回事、超限能截断。
 *
 * <p>本地没放 tokenizer.json 时整类跳过（估算路径另有用例覆盖），
 * 免得在没拉模型的机器上红一片。
 */
class EmbeddingTokenizerTest {

    private static Path modelDir() {
        return Paths.get(System.getProperty("bge.test.dir", "D:/dev-cache/bge-test"));
    }

    private static EmbeddingTokenizer real() {
        Path dir = modelDir();
        Assumptions.assumeTrue(Files.exists(dir.resolve("tokenizer.json")),
                "本地没有 tokenizer.json，跳过真实分词用例");
        EmbeddingTokenizer t = new EmbeddingTokenizer(dir.toString());
        t.init();
        assertTrue(t.available(), "分词器应加载成功");
        return t;
    }

    @Test
    @DisplayName("分词器能加载（native 库在 jar 里）")
    void loadsNative() {
        real();
    }

    @Test
    @DisplayName("纯中文：token 数与字数接近，但不相等")
    void chineseTokensAreNearCharCount() {
        EmbeddingTokenizer t = real();
        String text = "感冒是感受触冒风邪，邪犯卫表而导致的常见外感疾病，临床表现以鼻塞、流涕、喷嚏、咳嗽、头痛、恶寒、发热、全身不适为主。";
        int chars = text.replaceAll("\\s", "").length();
        int tokens = t.count(text).tokens();

        assertTrue(tokens >= chars * 0.8 && tokens <= chars * 1.4,
                "中文 token 数应落在字数的 0.8～1.4 倍之间，实际 " + tokens + " / " + chars);
    }

    @Test
    @DisplayName("带表格的正文：token 数明显多于汉字数")
    void tableTextCostsMoreTokens() {
        EmbeddingTokenizer t = real();
        String table = """
                | 病性 | 外邪袭肺，卫表不和，肺失宣肃 | 素体不强，卫外不固，易反复感邪 |
                | --- | --- | --- |
                | 证候 | 有风寒束表、风热犯表、暑湿伤表之别 | 有气虚、阴虚、阳虚之分 |
                """;
        int hanzi = 0;
        for (char c : table.toCharArray()) {
            if (c >= 0x4E00 && c <= 0x9FFF) {
                hanzi++;
            }
        }
        int tokens = t.count(table).tokens();
        assertTrue(tokens > hanzi, "竖线和空格也吃 token，总数应大于汉字数：" + tokens + " vs " + hanzi);
    }

    @Test
    @DisplayName("超限文本编码后被截到上限，末尾保留 [SEP]")
    void encodeTruncatesToLimit() {
        EmbeddingTokenizer t = real();
        String longText = "感冒是常见外感疾病。".repeat(80);
        assertTrue(t.count(longText).tokens() > EmbeddingTokenizer.MAX_TOKENS, "测试文本应超过上限");

        long[] ids = t.encode(longText, EmbeddingTokenizer.MAX_TOKENS);
        assertEquals(EmbeddingTokenizer.MAX_TOKENS, ids.length);
        assertEquals(102, ids[ids.length - 1], "末位应是 [SEP]（bge 词表 id=102）");
    }

    @Test
    @DisplayName("模型不在时降级估算，并标记 estimated")
    void fallsBackToEstimate() {
        EmbeddingTokenizer t = new EmbeddingTokenizer("/nonexistent/path");
        t.init();
        assertTrue(!t.available(), "没有模型文件应降级");

        EmbeddingTokenizer.TokenCount c = t.count("感冒是常见外感疾病。");
        assertTrue(c.estimated(), "降级时必须标记为估算值");
        assertTrue(c.tokens() > 0, "估算值不能是 0");
    }
}
