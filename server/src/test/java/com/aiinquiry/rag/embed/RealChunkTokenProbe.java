package com.aiinquiry.rag.embed;

import com.aiinquiry.kb.support.KbSplitter;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;
import java.util.List;

/**
 * 临时诊断：拿线上真实切片算 token 数，看「字数没超」的片实际有没有超。
 * 不是回归用例，验证完可删。
 */
class RealChunkTokenProbe {

    @Test
    @DisplayName("打印真实切片的字数与 token 数对照")
    void probe() throws Exception {
        Path f = Paths.get(System.getProperty("bge.test.dir", "D:/dev-cache/bge-test"))
                .resolve("real_chunks.tsv");
        Assumptions.assumeTrue(Files.exists(f), "没有样本文件，跳过");

        EmbeddingTokenizer t = new EmbeddingTokenizer("D:/dev-cache/bge-test");
        t.init();
        Assumptions.assumeTrue(t.available(), "分词器不可用，跳过");

        List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
        System.out.println("--- 字数 vs token ---");
        int over = 0;
        for (String line : lines) {
            int tab = line.indexOf('\t');
            if (tab <= 0 || !Character.isDigit(line.charAt(0))) {
                continue;
            }
            String id = line.substring(0, tab).trim();
            String b64 = line.substring(tab + 1).trim();
            if (b64.isEmpty()) {
                continue;
            }
            String text = new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);
            int chars = KbSplitter.count(text);
            int tokens = t.count(text).tokens();
            boolean need = tokens > EmbeddingTokenizer.MAX_TOKENS;
            if (need) {
                over++;
            }
            System.out.printf("#%s 字数=%d token=%d %s%n", id, chars, tokens,
                    need ? "<< 需要续切" : "");
        }
        System.out.println("超过 " + EmbeddingTokenizer.MAX_TOKENS + " 的有 " + over + " 片");
    }
}
