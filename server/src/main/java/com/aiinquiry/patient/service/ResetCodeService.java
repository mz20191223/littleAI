package com.aiinquiry.patient.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.patient.entity.AppUser;
import com.aiinquiry.patient.mapper.AppUserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 忘记密码：短码 + 验证码两段式。
 *
 * 为什么两段：个人订阅号没有网页授权，H5 侧拿不到 openid，公众号那边只知道
 * 「是谁发来的消息」，两边对不上。用短码当接头暗号 —— H5 显示短码，
 * 患者发到公众号，公众号按短码换出真正的验证码回给他，他再拿验证码回 H5 改密。
 * 验证码不出现在 H5，公众号这一步就绕不过去。
 *
 * 两段都只放内存：重启就没了，正好符合「五分钟有效」的语义，也不必为
 * 一次性数据建表。生产要跨实例时再换 Redis，接口不变。
 */
@Service
@RequiredArgsConstructor
public class ResetCodeService {

    private static final long SHORT_TTL = 5 * 60 * 1000L;
    private static final long CODE_TTL = 5 * 60 * 1000L;
    private static final long SEND_INTERVAL = 60 * 1000L;

    private final AppUserMapper userMapper;

    private final SecureRandom random = new SecureRandom();

    /** 短码 → 申请信息。换过验证码后仍留着，重复兑换返回同一个码（微信会重推消息） */
    private final ConcurrentHashMap<String, ShortRequest> shorts = new ConcurrentHashMap<>();
    /** 用户名 → 当前有效验证码，改密成功即删 */
    private final ConcurrentHashMap<String, ResetTicket> tickets = new ConcurrentHashMap<>();
    /** 用户名 → 上次申请时间，挡连点 */
    private final ConcurrentHashMap<String, Long> lastSend = new ConcurrentHashMap<>();

    /** 可变：verify 第一次兑换时生成，之后重复兑换读同一个值 */
    private static class ShortRequest {
        final String username;
        final long expireAt;
        volatile String verify;

        ShortRequest(String username, long expireAt) {
            this.username = username;
            this.expireAt = expireAt;
        }
    }

    private record ResetTicket(String code, String shortCode, long expireAt) {}

    /** 第一步：H5 报用户名，拿一个短码去公众号换验证码 */
    public String sendShort(String username) {
        String name = username == null ? "" : username.trim();
        AppUser user = userMapper.selectOne(new LambdaQueryWrapper<AppUser>().eq(AppUser::getUsername, name));
        if (user == null) {
            // 不区分「没这个人」和「密码忘了」——分开说等于送一个用户名探测器
            throw BizException.badRequest("账号不存在，请检查一下用户名");
        }
        long now = System.currentTimeMillis();
        Long prev = lastSend.get(name);
        if (prev != null && now - prev < SEND_INTERVAL) {
            throw BizException.badRequest("刚发过申请，请稍等一分钟再试");
        }
        sweep(now);
        String code;
        do {
            code = digits(4);
        } while (shorts.containsKey(code));
        shorts.put(code, new ShortRequest(name, now + SHORT_TTL));
        lastSend.put(name, now);
        return code;
    }

    /** 第二步：公众号收到「忘记密码 短码」，换出验证码回给患者 */
    public String exchange(String shortCode) {
        long now = System.currentTimeMillis();
        ShortRequest req = shorts.get(shortCode);
        if (req == null || req.expireAt < now) {
            shorts.remove(shortCode);
            throw BizException.badRequest("短码不对或已过期，请回到页面重新获取");
        }
        // 同一个短码重复兑换必须回同一个验证码：微信没在 5 秒内收到响应会重推，
        // 每次都生成新码的话患者会收到三条、只有最后一条有效，纯属找骂。
        if (req.verify == null) {
            req.verify = digits(6);
            tickets.put(req.username, new ResetTicket(req.verify, shortCode, now + CODE_TTL));
        }
        return req.verify;
    }

    /** 第三步：H5 拿验证码 + 新密码改密 */
    @Transactional
    public void reset(String username, String code, String newPassword) {
        String name = username == null ? "" : username.trim();
        if (newPassword == null || newPassword.length() < 6 || newPassword.length() > 32) {
            throw BizException.badRequest("新密码要 6 到 32 位");
        }
        ResetTicket ticket = tickets.get(name);
        if (ticket == null || ticket.expireAt < System.currentTimeMillis()) {
            tickets.remove(name);
            throw BizException.badRequest("验证码已过期，请重新获取");
        }
        if (!ticket.code().equals(code == null ? "" : code.trim())) {
            throw BizException.badRequest("验证码不对");
        }
        AppUser user = userMapper.selectOne(new LambdaQueryWrapper<AppUser>().eq(AppUser::getUsername, name));
        if (user == null) {
            throw BizException.badRequest("账号不存在");
        }
        userMapper.update(null, new LambdaUpdateWrapper<AppUser>()
                .eq(AppUser::getId, user.getId())
                .set(AppUser::getPasswordHash, Password.hash(newPassword))
                // 改完密码把旧令牌清掉：别的设备拿旧令牌还能继续用，不安全
                .set(AppUser::getToken, null));
        tickets.remove(name);
        shorts.remove(ticket.shortCode());
        lastSend.remove(name);
    }

    private void sweep(long now) {
        shorts.entrySet().removeIf(e -> e.getValue().expireAt < now);
        tickets.entrySet().removeIf(e -> e.getValue().expireAt < now);
    }

    private String digits(int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(random.nextInt(10));
        return sb.toString();
    }
}
