package com.aiinquiry.patient.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.patient.dto.UserVO;
import com.aiinquiry.patient.entity.AppUser;
import com.aiinquiry.patient.mapper.AppUserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 账号密码：登录、退出。**没有独立的注册动作** —— 见 signIn。
 *
 * 两条设计上的取舍值得记下来：
 *
 * 一、「登录即注册」。患者不必先想清楚「我是新用户还是老用户」，填个名字和密码就行：
 * 名字没被占就当场给他建号，占了他就是老用户、照常校验密码。少一个分叉，
 * 就少一批「点进注册页又退出去」的人。
 * 代价是：他要是把自己注册过的用户名打错了，系统会顺着给他建一个新号，
 * 老记录不在里头。所以出错文案里得提醒这一句，不能只说「密码不对」。
 *
 * 二、「注册即继承」。游客问了一轮再来建号，我们不去搬数据，而是把他本机那个游客账号
 * 原地改成正式账号（补上用户名和密码）。档案、问诊记录、正在问的那次会话
 * 原本就挂在这个 user_id 上，改一行就全跟过来了。
 * 搬家式的做法（新建账号 + 批量 update 外键）在事务里也能做对，但要考虑中途失败、
 * 要考虑会话还在内存里，越想越容易漏。能少搬一次就少搬一次。
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    /** 4-20 位字母数字下划线：够用，且不会出现看不见的字符导致「同一个名字注册不上」 */
    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9_]{4,20}$");

    /** 一台设备一个令牌，登录即刷新；暂不支持同一个账号多端同时在线 */
    private final AppUserMapper userMapper;

    /**
     * 一个入口顶注册和登录两件事。
     *
     * 先看名字在不在：不在就建号（顺手把本机游客升级），在就校验密码。
     * 用户名和密码的格式先统一校验 —— 老用户把密码打成 3 位时会看到「密码要 6 到 32 位」，
     * 比笼统的「用户名或密码不对」更容易自己反应过来是打错了。
     */
    @Transactional
    public UserVO signIn(String username, String password, String deviceId) {
        String name = checkName(username);
        checkPassword(password);
        AppUser user = userMapper.selectOne(new LambdaQueryWrapper<AppUser>().eq(AppUser::getUsername, name));
        if (user != null) {
            if (!Password.matches(password, user.getPasswordHash())) {
                // 不区分「没这个人」和「密码不对」，但不这么说又会让打错名字的人以为账号丢了
                throw BizException.badRequest("用户名或密码不对。如果这个名字不是你注册过的，换一个用户名就是新建");
            }
            user.setToken(newToken());
            user.setLastActiveAt(LocalDateTime.now());
            userMapper.updateById(user);
            UserVO vo = vo(user);
            vo.setCreated(false);
            return vo;
        }
        return createOrUpgrade(name, password, deviceId);
    }

    /** 名字没被占：本机有游客行就原地升级，没有就新插一行 */
    @Transactional
    public UserVO createOrUpgrade(String name, String password, String deviceId) {
        if (userMapper.selectCount(new LambdaQueryWrapper<AppUser>().eq(AppUser::getUsername, name)) > 0) {
            throw BizException.badRequest("这个用户名已经有人用了，换一个");
        }

        LocalDateTime now = LocalDateTime.now();
        AppUser user = latestGuest(deviceId);
        boolean created = user == null;
        if (created) {
            user = new AppUser();
            user.setCreatedAt(now);
            if (StringUtils.hasText(deviceId)) {
                user.setDeviceId(deviceId.trim());
            }
        }
        user.setUsername(name);
        user.setPasswordHash(Password.hash(password));
        user.setToken(newToken());
        user.setLastActiveAt(now);
        if (created) {
            userMapper.insert(user);
        } else {
            userMapper.updateById(user);
        }
        UserVO vo = vo(user);
        vo.setCreated(true);
        return vo;
    }

    /** 兼容老接口：语义上就是「建号」，现在只剩同一条路径 */
    @Transactional
    public UserVO register(String username, String password, String deviceId) {
        return createOrUpgrade(checkName(username), checkPassword(password), deviceId);
    }

    public UserVO loginPassword(String username, String password) {
        String name = username == null ? "" : username.trim();
        if (name.isEmpty() || password == null || password.isEmpty()) {
            throw BizException.badRequest("请输入用户名和密码");
        }
        AppUser user = userMapper.selectOne(new LambdaQueryWrapper<AppUser>().eq(AppUser::getUsername, name));
        // 「没这个人」和「密码不对」回同一句：分开说等于送一个用户名探测器
        if (user == null || !Password.matches(password, user.getPasswordHash())) {
            throw BizException.badRequest("用户名或密码不对");
        }
        user.setToken(newToken());
        user.setLastActiveAt(LocalDateTime.now());
        userMapper.updateById(user);
        return vo(user);
    }

    private String checkName(String username) {
        String name = username == null ? "" : username.trim();
        if (!NAME.matcher(name).matches()) {
            throw BizException.badRequest("用户名要 4-20 位，只能用字母、数字或下划线");
        }
        return name;
    }

    private String checkPassword(String password) {
        if (password == null || password.length() < 6 || password.length() > 32) {
            throw BizException.badRequest("密码要 6 到 32 位");
        }
        return password;
    }

    @Transactional
    public void logout(String token) {
        if (!StringUtils.hasText(token)) {
            return;
        }
        AppUser user = userMapper.selectOne(new LambdaQueryWrapper<AppUser>().eq(AppUser::getToken, token));
        if (user == null) {
            return;
        }
        // updateById 会跳过 null 字段，清不掉令牌，这里必须显式 set null
        userMapper.update(null, new LambdaUpdateWrapper<AppUser>()
                .eq(AppUser::getId, user.getId())
                .set(AppUser::getToken, null));
    }

    /** 按令牌认人，暂时只在需要「我是谁」的地方用；接口鉴权还没做强，见待办 */
    public AppUser byToken(String token) {
        if (!StringUtils.hasText(token)) {
            return null;
        }
        return userMapper.selectOne(new LambdaQueryWrapper<AppUser>().eq(AppUser::getToken, token));
    }

    private AppUser latestGuest(String deviceId) {
        if (!StringUtils.hasText(deviceId)) {
            return null;
        }
        // 只认游客行（username 为空）：同一台设备注册过账号后还会再产生游客行，
        // 取最新那条，不会把之前注册好的账号又当成游客升级一遍
        return userMapper.selectOne(new LambdaQueryWrapper<AppUser>()
                .eq(AppUser::getDeviceId, deviceId.trim())
                .isNull(AppUser::getUsername)
                .orderByDesc(AppUser::getId)
                .last("limit 1"));
    }

    private UserVO vo(AppUser u) {
        UserVO vo = new UserVO();
        vo.setUserId(u.getId());
        vo.setUsername(u.getUsername());
        // 打码名必须有：登录页只把打码值写进本地 localStorage（不存完整账号），
        // 患者端靠它判断「已登录」。漏了这里会登录后仍显示「登录保存记录」。
        vo.setUsernameMasked(UserVO.mask(u.getUsername()));
        vo.setToken(u.getToken());
        vo.setNickname(u.getNickname());
        return vo;
    }

    public static String newToken() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
