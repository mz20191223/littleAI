package com.aiinquiry.patient.service;

import com.aiinquiry.common.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * 微信登录：code 换 openid。
 *
 * 只做这一件事。昵称头像不取 —— 2022 年之后那些接口就收紧了，
 * 姓名性别生日本来就得患者自己填，问诊人档案里已经存着。
 *
 * 注意 jscode2session 的两种失败：
 * ① HTTP 层正常、返回里带 errcode（code 已用过 / 过期 / appid 对不上）；
 * ② 网络不通。
 * 两者都要变成人话的报错，不能让患者看到一串数字。
 */
@Slf4j
@Service
public class WxService {

    private static final String URL =
            "https://api.weixin.qq.com/sns/jscode2session?appid=%s&secret=%s&js_code=%s&grant_type=authorization_code";

    @Value("${wx.app-id:}")
    private String appId;

    @Value("${wx.app-secret:}")
    private String appSecret;

    private final RestTemplate rest = new RestTemplate();

    private final ObjectMapper json = new ObjectMapper();

    /** 换 openid；换不到就抛，交给上层变成患者能看懂的话 */
    public String openId(String code) {
        if (!StringUtils.hasText(code)) {
            throw BizException.badRequest("没有拿到登录凭证，请重进一次");
        }
        if (!StringUtils.hasText(appId) || !StringUtils.hasText(appSecret)) {
            throw BizException.badRequest("服务端还没配小程序的 AppID / Secret");
        }

        String body;
        try {
            body = rest.getForObject(String.format(URL, appId, appSecret, code), String.class);
        } catch (Exception e) {
            log.warn("jscode2session 调不通：{}", e.getMessage());
            throw BizException.badRequest("连不上微信服务器，稍后再试");
        }

        try {
            JsonNode node = json.readTree(body);
            String openId = node.path("openid").asText(null);
            if (StringUtils.hasText(openId)) {
                return openId;
            }
            int errcode = node.path("errcode").asInt(0);
            String errmsg = node.path("errmsg").asText("");
            log.warn("jscode2session 返回失败 errcode={} errmsg={}", errcode, errmsg);
            // 40163：code 已被用过（患者连点两下登录就会遇到）；40029：code 无效
            if (errcode == 40163 || errcode == 40029) {
                throw BizException.badRequest("登录凭证已失效，请重进一次");
            }
            if (errcode == 40125 || errcode == 40013) {
                throw BizException.badRequest("小程序 AppID / Secret 配错了");
            }
            throw BizException.badRequest("微信登录失败（" + errcode + "）" + errmsg);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("jscode2session 返回解析不了：{}", body);
            throw BizException.badRequest("微信返回的内容看不懂，稍后再试");
        }
    }

    /** 给后台看的配置状态，不返回 secret */
    public Map<String, Object> status() {
        return Map.of("appId", StringUtils.hasText(appId) ? appId : "", "secretConfigured", StringUtils.hasText(appSecret));
    }
}
