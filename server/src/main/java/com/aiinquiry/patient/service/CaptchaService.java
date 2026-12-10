package com.aiinquiry.patient.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.patient.dto.CaptchaVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 字符图形验证码 —— 挡的是「拿脚本直接调登录接口撞密码」，不是专业风控。
 *
 * 从拼图滑块换成字符图：滑块那套在手机上一整块图占掉半屏，登录页被挤得没法看。
 * 字符图只有一张小图 + 一个输入框，体积小得多，输入也比拖动省事。
 *
 * 一次验证的完整流程：
 *   1. 前端要一张图 → 服务端随机生成 4 位字符，画进带干扰的图里，答案只存服务端内存；
 *   2. 用户输入字符 → check() 比对（忽略大小写），对上就把这张标记「已通过」；错一次作废换题；
 *   3. 登录时带上这张的号 → consume() 确认已通过并立刻销毁，同一张不能登第二次。
 *
 * 字符集去掉了 0/O/1/I/l 这类容易看混的，避免用户输错。
 */
@Slf4j
@Service
public class CaptchaService {

    private static final int W = 120;
    private static final int H = 40;
    private static final int LEN = 4;

    /** 去掉易混淆的 0/O/1/I/l */
    private static final char[] CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    /** 一张图 10 分钟有效，理由同旧版滑块 */
    private static final long TTL_MS = 10 * 60 * 1000L;

    private final Map<String, Challenge> store = new ConcurrentHashMap<>();

    private final Random random = new Random();

    public CaptchaVO create() {
        sweep();
        StringBuilder text = new StringBuilder(LEN);
        for (int i = 0; i < LEN; i++) {
            text.append(CHARS[random.nextInt(CHARS.length)]);
        }

        Challenge c = new Challenge();
        c.text = text.toString();
        c.expireAt = System.currentTimeMillis() + TTL_MS;
        store.put(c.id, c);

        CaptchaVO vo = new CaptchaVO();
        vo.setId(c.id);
        vo.setImg(png(paint(text.toString())));
        return vo;
    }

    /**
     * 比对用户输入的字符（忽略大小写、去空格）。
     * 对上就挂牌「已通过」；对不上直接作废这张，要重试就得换题 ——
     * 不作废的话一次机会可以无限试，暴力破解成本太低。
     */
    public void check(String id, String input) {
        Challenge c = store.get(id);
        if (c == null || c.expireAt < System.currentTimeMillis()) {
            store.remove(id);
            throw BizException.badRequest("验证已过期，换一张");
        }
        if (input == null || !c.text.equalsIgnoreCase(input.trim().replaceAll("\\s", ""))) {
            store.remove(id);
            throw BizException.badRequest("验证码不对，换一张再来");
        }
        c.passed = true;
    }

    /**
     * 登录前调用：确认这张确实输对了，然后销毁。
     * 销毁放在这里而不是 check() 里 —— 输对了却因为密码打错没能登录的人，
     * 应该还能接着改密码，不该被逼着重新输一次。
     */
    public void consume(String id) {
        if (id == null || id.isBlank()) {
            throw BizException.badRequest("请输入验证码");
        }
        Challenge c = store.remove(id);
        if (c == null || !c.passed || c.expireAt < System.currentTimeMillis()) {
            throw BizException.badRequest("验证码没通过，换一张再来");
        }
    }

    /** 顺手清掉过期题目，省得没人登录时内存一直涨 */
    private void sweep() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, Challenge>> it = store.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().expireAt < now) {
                it.remove();
            }
        }
    }

    /** 现画一张小图：浅色底 + 干扰线 + 噪点 + 逐个轻微旋转的字符 */
    private BufferedImage paint(String text) {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        g.setColor(new Color(238, 241, 236));
        g.fillRect(0, 0, W, H);

        // 干扰线
        g.setStroke(new BasicStroke(1f));
        for (int i = 0; i < 6; i++) {
            g.setColor(new Color(120 + random.nextInt(80), 130 + random.nextInt(70), 130 + random.nextInt(70), 150));
            int x1 = random.nextInt(W);
            int y1 = random.nextInt(H);
            g.drawLine(x1, y1, x1 + random.nextInt(60) - 30, y1 + random.nextInt(30) - 15);
        }

        // 噪点
        for (int i = 0; i < 40; i++) {
            g.setColor(new Color(random.nextInt(180), random.nextInt(180), random.nextInt(180)));
            g.fillRect(random.nextInt(W), random.nextInt(H), 1, 1);
        }

        // 字符：每个独立旋转、独立颜色。用子 Graphics2D 隔离变换，画完即弃
        int step = (W - 20) / LEN;
        for (int i = 0; i < text.length(); i++) {
            Graphics2D cg = (Graphics2D) g.create();
            cg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            cg.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 23));
            cg.setColor(new Color(30 + random.nextInt(80), 50 + random.nextInt(70), 40 + random.nextInt(70)));
            cg.translate(10 + i * step, 0);
            cg.rotate((random.nextDouble() - 0.5) * 0.4, step / 2.0, H / 2.0);
            cg.drawString(String.valueOf(text.charAt(i)), 0, 28 + random.nextInt(4));
            cg.dispose();
        }

        // 边框
        g.setTransform(new java.awt.geom.AffineTransform());
        g.setColor(new Color(210, 216, 208));
        g.setStroke(new BasicStroke(1f));
        g.drawRect(0, 0, W - 1, H - 1);
        g.dispose();
        return img;
    }

    private String png(BufferedImage img) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (IOException e) {
            log.error("验证码出图失败", e);
            throw new BizException(50000, 500, "验证码生成失败，稍后再试");
        }
    }

    private static class Challenge {
        final String id = UUID.randomUUID().toString().replace("-", "");
        String text;
        long expireAt;
        volatile boolean passed;
    }
}
