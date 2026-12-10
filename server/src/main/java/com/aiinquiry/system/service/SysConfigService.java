package com.aiinquiry.system.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.system.entity.SysConfig;
import com.aiinquiry.system.mapper.SysConfigMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 系统配置的读写。
 *
 * 只有一个规矩：键（config_key）由数据决定，后台只许改正文。
 * 键一改，小程序那边就读不到了，而且是静默读不到 —— 页面会退回兜底文案，没人会发现。
 */
@Service
@RequiredArgsConstructor
public class SysConfigService {

    private final SysConfigMapper mapper;

    /** 后台列表：按 id 排，配置项是人工维护的少量条目，不排序反而更稳 */
    public List<SysConfig> list() {
        return mapper.selectList(new LambdaQueryWrapper<SysConfig>().orderByAsc(SysConfig::getId));
    }

    /**
     * 患者端（小程序登录页）要用的协议、政策正文。
     *
     * 只放行这两条：本表还存着运营参数（每日问诊次数上限之类），
     * 那些既不该出现在患者手机上，也免得有人拿它推算出限流策略。
     * 以后要给患者端加新正文（比如客服电话这种），把键补进这个名单。
     */
    private static final List<String> PUBLIC_KEYS = List.of("user_agreement", "privacy_policy");

    /**
     * 患者端要读的开关。和上一条分开，因为它们不是正文：
     * 正文是「弹出来给患者看的一段话」，开关是「某块功能开不开」，
     * 混在一个接口里，前端就得靠键名去猜自己拿到的是哪一种。
     *
     * <p>只放行 H5 用得上的：现在只有「登录入口开不开」。限流参数这类
     * 绝不能进来 —— 患者拿到「每天 100 次」就知道上限在哪。
     */
    private static final List<String> SWITCH_KEYS = List.of("h5_login_enabled");

    /** 患者端开关，读不到就返回空表，前端按默认值走 */
    public Map<String, String> publicSwitches() {
        Map<String, String> out = new LinkedHashMap<>();
        for (SysConfig c : list()) {
            if (SWITCH_KEYS.contains(c.getConfigKey())) {
                out.put(c.getConfigKey(), c.getConfigValue() == null ? "" : c.getConfigValue().trim());
            }
        }
        return out;
    }

    /**
     * 给小程序用的精简列表：只要键、名、正文。
     * remark 是内部备注（「这栏别删」之类），不该出现在患者手机上，所以真剔掉，
     * 而不是靠前端不渲染 —— 前端不渲染，抓个包照样看得见。
     */
    public List<SysConfig> docs() {
        List<SysConfig> out = new ArrayList<>();
        for (SysConfig c : list()) {
            if (!PUBLIC_KEYS.contains(c.getConfigKey())) {
                continue;
            }
            SysConfig slim = new SysConfig();
            slim.setConfigKey(c.getConfigKey());
            slim.setConfigName(c.getConfigName());
            slim.setConfigValue(c.getConfigValue());
            out.add(slim);
        }
        return out;
    }

    public SysConfig get(String key) {
        SysConfig c = mapper.selectOne(new LambdaQueryWrapper<SysConfig>().eq(SysConfig::getConfigKey, key));
        if (c == null) {
            throw BizException.badRequest("没有这个配置项：" + key);
        }
        return c;
    }

    /**
     * 取一个整数配置，取不到就用兜底值。
     *
     * 不用 {@link #get(String)}：那条路找不到配置就抛异常，适合「后台点开某项去编辑」，
     * 不适合「跑到一半读一个开关」。配置被误删、被改成汉字、被清空都会发生，
     * 不能让这种事把问诊拦在门口 —— 读不到就按默认值走。
     */
    public int intValue(String key, int def) {
        try {
            SysConfig c = mapper.selectOne(new LambdaQueryWrapper<SysConfig>()
                    .eq(SysConfig::getConfigKey, key));
            if (c == null || c.getConfigValue() == null || c.getConfigValue().isBlank()) {
                return def;
            }
            return Integer.parseInt(c.getConfigValue().trim());
        } catch (Exception e) {
            return def;
        }
    }

    @Transactional
    public SysConfig save(String key, String name, String value, String remark) {
        SysConfig c = get(key);
        if (name != null && !name.isBlank()) {
            c.setConfigName(name.trim());
        }
        if (value != null) {
            c.setConfigValue(value);
        }
        if (remark != null) {
            c.setRemark(remark);
        }
        // 置空再更新：updateById 会把读出来的旧 updatedAt 一起写回去，
        // 那样 DB 上的 ON UPDATE CURRENT_TIMESTAMP 就被覆盖成本次更新前的时间了
        c.setUpdatedAt(null);
        mapper.updateById(c);
        return get(key);
    }
}
