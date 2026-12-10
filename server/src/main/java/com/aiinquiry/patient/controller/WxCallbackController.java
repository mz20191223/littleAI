package com.aiinquiry.patient.controller;

import com.aiinquiry.patient.service.ResetCodeService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 公众号消息回调：只处理「忘记密码 + 短码」这一件事。
 *
 * 走被动回复而不是客服消息接口：个人订阅号拿不到客服接口权限，
 * 但被动回复是基础能力，5 秒内把 XML 返回给微信就行，不需要认证。
 * 明文模式，不配 EncodingAESKey —— 信息只有短码和验证码，不是敏感病历，
 * 真要上量再换安全模式。
 */
@Slf4j
@RestController
@RequestMapping("/api/patient/wx-callback")
@RequiredArgsConstructor
public class WxCallbackController {

    private final ResetCodeService resetCodeService;

    /** 和公众号后台填的 Token 一致，用户自己在配置里给 */
    @Value("${wx.mp-token:aiinquiry2026}")
    private String token;

    /** 微信没收到响应会重推，按 MsgId 排掉，避免患者收到三条一样的验证码 */
    private final ConcurrentHashMap<String, Long> seenMsg = new ConcurrentHashMap<>();

    /** 直接发 4 位短码，或按老说法发「忘记密码 1234」，都算换码请求 */
    private static final Pattern FORGOT = Pattern.compile("(?:忘记密码\\s*)?(\\d{4})");

    /** 公众号后台点「提交」时微信发来的验签，原样回 echostr 才算配置成功 */
    @GetMapping(produces = "text/plain;charset=UTF-8")
    public String verify(String signature, String timestamp, String nonce, String echostr) {
        if (!sign(timestamp, nonce).equals(signature)) {
            return "invalid";
        }
        return echostr == null ? "" : echostr;
    }

    /** 患者发来的文本消息，5 秒内必须返回 XML */
    @PostMapping(produces = MediaType.TEXT_XML_VALUE)
    public String message(@RequestBody(required = false) String body) {
        try {
            String from = text(body, "FromUserName");
            String to = text(body, "ToUserName");
            String content = text(body, "Content");
            String msgId = text(body, "MsgId");
            if (from == null || to == null) {
                return "success";
            }
            // 排重：五分钟内的同一条消息只回一次
            if (msgId != null && !msgId.isEmpty()) {
                long now = System.currentTimeMillis();
                seenMsg.entrySet().removeIf(e -> e.getValue() < now - 5 * 60 * 1000L);
                if (seenMsg.putIfAbsent(msgId, now) != null) {
                    return "success";
                }
            }
            Matcher m = FORGOT.matcher(content == null ? "" : content.trim());
            String reply;
            if (m.matches()) {
                try {
                    String verify = resetCodeService.exchange(m.group(1));
                    reply = "您的验证码是 " + verify + "，5 分钟内有效。请在页面输入后设置新密码。";
                } catch (RuntimeException e) {
                    reply = e.getMessage() == null ? "短码无效，请重新获取" : e.getMessage();
                }
            } else {
                reply = "直接发送页面上的 4 位短码，就能拿到改密验证码。";
            }
            return replyXml(from, to, reply);
        } catch (Exception e) {
            log.warn("公众号消息处理失败：{}", e.getMessage());
            // 回 success 而不是报错：否则微信会一直重推这条消息
            return "success";
        }
    }

    private String sign(String timestamp, String nonce) {
        try {
            String[] parts = new String[]{token, timestamp == null ? "" : timestamp, nonce == null ? "" : nonce};
            Arrays.sort(parts);
            String raw = String.join("", parts);
            byte[] sha = MessageDigest.getInstance("SHA-1").digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : sha) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private String text(String xml, String tag) {
        if (xml == null || xml.isEmpty()) return null;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            // 关掉外部实体，防 XXE：微信的消息体不可信
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            var doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            var nodes = doc.getElementsByTagName(tag);
            return nodes.getLength() > 0 ? nodes.item(0).getTextContent() : null;
        } catch (Exception e) {
            log.warn("解析公众号 XML 失败：{}", e.getMessage());
            return null;
        }
    }

    private String replyXml(String toUser, String fromUser, String content) {
        String esc = content.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return "<xml>"
                + "<ToUserName><![CDATA[" + toUser + "]]></ToUserName>"
                + "<FromUserName><![CDATA[" + fromUser + "]]></FromUserName>"
                + "<CreateTime>" + System.currentTimeMillis() / 1000 + "</CreateTime>"
                + "<MsgType><![CDATA[text]]></MsgType>"
                + "<Content><![CDATA[" + esc + "]]></Content>"
                + "</xml>";
    }
}
