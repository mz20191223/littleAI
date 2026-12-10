package com.aiinquiry.admin.service;

import com.aiinquiry.admin.dto.PatientUserDtos;
import com.aiinquiry.common.BizException;
import com.aiinquiry.common.PageVO;
import com.aiinquiry.consult.entity.ConsultRecord;
import com.aiinquiry.consult.mapper.ConsultRecordMapper;
import com.aiinquiry.patient.entity.AppUser;
import com.aiinquiry.patient.entity.PatientMember;
import com.aiinquiry.patient.mapper.AppUserMapper;
import com.aiinquiry.patient.mapper.PatientMemberMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 后台查看患者用户。
 *
 * 只读：不做新增/改密码/停用。患者账号归患者自己，后台代改密码等于能冒名登录，
 * 这条线不碰。要看的是「谁在用、用了多少」，纯查询。
 *
 * 统计放在这里现算而不是落列：用户量和问诊量都不大，两次 group by 的代价远小于
 * 维护一份容易过期的冗余计数。
 */
@Service
@RequiredArgsConstructor
public class PatientUserService {

    private final AppUserMapper userMapper;
    private final ConsultRecordMapper recordMapper;
    private final PatientMemberMapper memberMapper;

    /** 列表：关键词匹配账号/昵称/设备号，按最近活跃倒序 */
    public PageVO<PatientUserDtos.UserVO> list(String keyword, Integer page, Integer size) {
        LambdaQueryWrapper<AppUser> q = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String k = keyword.trim();
            q.and(w -> w.like(AppUser::getUsername, k)
                    .or().like(AppUser::getNickname, k)
                    .or().like(AppUser::getDeviceId, k));
        }
        q.orderByDesc(AppUser::getLastActiveAt);

        long total = userMapper.selectCount(q);
        if (total == 0) {
            return PageVO.of(0, List.of());
        }
        if (page != null || size != null) {
            q.last(PageVO.limit(page, size));
        }
        List<AppUser> users = userMapper.selectList(q);

        List<Integer> ids = users.stream().map(AppUser::getId).toList();
        Map<Integer, Long> recordCounts = recordCounts(ids);
        Map<Integer, Long> memberCounts = memberCounts(ids);

        List<PatientUserDtos.UserVO> rows = users.stream()
                .map(u -> toVO(u, recordCounts, memberCounts)).toList();
        return PageVO.of(total, rows);
    }

    /** 详情：基本信息 + 设备号/openid + 这个账号建的就诊人档案 */
    public PatientUserDtos.DetailVO detail(Integer id) {
        AppUser u = userMapper.selectById(id);
        if (u == null) {
            throw BizException.notFound("用户不存在，可能已经被删了");
        }

        PatientUserDtos.DetailVO d = new PatientUserDtos.DetailVO();
        d.setUser(toVO(u, recordCounts(List.of(id)), memberCounts(List.of(id))));
        d.setDeviceId(u.getDeviceId());
        d.setOpenId(u.getOpenId());

        List<PatientMember> members = memberMapper.selectList(
                new LambdaQueryWrapper<PatientMember>()
                        .eq(PatientMember::getUserId, id)
                        .orderByDesc(PatientMember::getIsSelf)
                        .orderByAsc(PatientMember::getId));
        d.setMembers(members.stream().map(this::toBrief).toList());
        return d;
    }

    private PatientUserDtos.UserVO toVO(AppUser u,
                                        Map<Integer, Long> recordCounts,
                                        Map<Integer, Long> memberCounts) {
        PatientUserDtos.UserVO v = new PatientUserDtos.UserVO();
        v.setId(u.getId());
        v.setUsername(u.getUsername());
        v.setNickname(u.getNickname());
        v.setSource(sourceOf(u));
        v.setRecordCount(recordCounts.getOrDefault(u.getId(), 0L).intValue());
        v.setMemberCount(memberCounts.getOrDefault(u.getId(), 0L).intValue());
        v.setCreatedAt(u.getCreatedAt());
        v.setLastActiveAt(u.getLastActiveAt());
        return v;
    }

    private PatientUserDtos.MemberBrief toBrief(PatientMember m) {
        PatientUserDtos.MemberBrief b = new PatientUserDtos.MemberBrief();
        b.setId(m.getId());
        b.setName(m.getName());
        b.setRelation(m.getRelation());
        b.setGender(m.getGender());
        b.setBirthday(m.getBirthday());
        b.setStatus(m.getStatus());
        return b;
    }

    /** 来源只做个标签，不暴露 openid/设备号原文到列表 */
    private String sourceOf(AppUser u) {
        if (u.getOpenId() != null && !u.getOpenId().isBlank()) {
            return "小程序";
        }
        if (u.getUsername() != null && !u.getUsername().isBlank()) {
            return "注册";
        }
        return "游客";
    }

    /** 一次 group by 拿全部用户的问诊次数，避免 N+1 */
    private Map<Integer, Long> recordCounts(List<Integer> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        QueryWrapper<ConsultRecord> q = new QueryWrapper<>();
        q.select("user_id", "COUNT(*) AS cnt").in("user_id", ids).groupBy("user_id");
        return recordMapper.selectMaps(q).stream().collect(Collectors.toMap(
                m -> ((Number) m.get("user_id")).intValue(),
                m -> ((Number) m.get("cnt")).longValue(),
                (a, b) -> a));
    }

    /** 一次 group by 拿全部用户的建档人数 */
    private Map<Integer, Long> memberCounts(List<Integer> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        QueryWrapper<PatientMember> q = new QueryWrapper<>();
        q.select("user_id", "COUNT(*) AS cnt").in("user_id", ids).groupBy("user_id");
        return memberMapper.selectMaps(q).stream().collect(Collectors.toMap(
                m -> ((Number) m.get("user_id")).intValue(),
                m -> ((Number) m.get("cnt")).longValue(),
                (a, b) -> a));
    }
}
