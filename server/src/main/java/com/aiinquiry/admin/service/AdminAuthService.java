package com.aiinquiry.admin.service;

import com.aiinquiry.admin.dto.AdminDtos;
import com.aiinquiry.admin.entity.AdminPermission;
import com.aiinquiry.admin.entity.AdminRole;
import com.aiinquiry.admin.entity.AdminRolePermission;
import com.aiinquiry.admin.entity.AdminUser;
import com.aiinquiry.admin.entity.AdminUserRole;
import com.aiinquiry.admin.mapper.AdminPermissionMapper;
import com.aiinquiry.admin.mapper.AdminRoleMapper;
import com.aiinquiry.admin.mapper.AdminRolePermissionMapper;
import com.aiinquiry.admin.mapper.AdminUserMapper;
import com.aiinquiry.admin.mapper.AdminUserRoleMapper;
import com.aiinquiry.common.BizException;
import com.aiinquiry.patient.service.Password;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 后台登录与权限计算。
 *
 * 权限怎么算：账号 → 角色 → 权限点，取并集。超管角色（code=SUPER_ADMIN）
 * 直接返回一个 {@code *}，不再查关联表 —— 超管要「以后新增权限点自动拥有」，
 * 否则每加一个模块就得回来补一条关联，而补表这种活一定会漏。
 *
 * 令牌为什么不用 JWT：一个服务、一张 token 列，查库一次就能认人，
 * 停用账号、改密码、退出登录都能让它当场失效。JWT 省的那次查询，
 * 换不来「停用之后还能继续用 24 小时」这种问题的解释成本。
 */
@Service
@RequiredArgsConstructor
public class AdminAuthService {

    public static final String SUPER = "SUPER_ADMIN";
    public static final String ALL = "*";

    private final AdminUserMapper userMapper;
    private final AdminRoleMapper roleMapper;
    private final AdminUserRoleMapper userRoleMapper;
    private final AdminRolePermissionMapper rolePermMapper;
    private final AdminPermissionMapper permMapper;

    /** 登录：账号密码对了就换一个新令牌，旧令牌立刻作废（同一账号只保留一处登录态） */
    public AdminDtos.LoginVO login(String username, String password) {
        if (!StringUtils.hasText(username) || !StringUtils.hasText(password)) {
            throw BizException.badRequest("请填账号和密码");
        }
        AdminUser u = userMapper.selectOne(Wrappers.<AdminUser>lambdaQuery()
                .eq(AdminUser::getUsername, username.trim()));
        // 账号不存在和密码不对给同一句话：分开写等于告诉别人哪些账号是真的
        if (u == null || !Password.matches(password, u.getPasswordHash())) {
            throw BizException.unauthorized("账号或密码不对");
        }
        if (!Integer.valueOf(1).equals(u.getStatus())) {
            throw BizException.forbidden("这个账号已停用，请联系超级管理员");
        }

        String token = UUID.randomUUID().toString().replace("-", "");
        u.setToken(token);
        u.setLastLoginAt(LocalDateTime.now());
        userMapper.updateById(u);

        Set<String> perms = permsOf(u.getId());
        AdminDtos.LoginVO vo = new AdminDtos.LoginVO();
        vo.setToken(token);
        vo.setUser(toVO(u));
        vo.setPerms(new ArrayList<>(perms));
        vo.setSuperAdmin(perms.contains(ALL));
        return vo;
    }

    /** 按令牌认人。停用的账号一律认不出来 —— 停用时要连令牌一起清 */
    public AdminUser byToken(String token) {
        if (!StringUtils.hasText(token)) {
            return null;
        }
        AdminUser u = userMapper.selectOne(Wrappers.<AdminUser>lambdaQuery()
                .eq(AdminUser::getToken, token.trim()));
        if (u == null || !Integer.valueOf(1).equals(u.getStatus())) {
            return null;
        }
        return u;
    }

    public void logout(Integer userId) {
        AdminUser u = userMapper.selectById(userId);
        if (u == null) {
            return;
        }
        u.setToken(null);
        userMapper.updateById(u);
    }

    /** 这个账号的角色（只算启用中的） */
    public List<AdminRole> rolesOf(Integer userId) {
        List<AdminUserRole> links = userRoleMapper.selectList(Wrappers.<AdminUserRole>lambdaQuery()
                .eq(AdminUserRole::getUserId, userId));
        if (links.isEmpty()) {
            return List.of();
        }
        List<Integer> ids = links.stream().map(AdminUserRole::getRoleId).toList();
        return roleMapper.selectBatchIds(ids).stream()
                .filter(r -> Integer.valueOf(1).equals(r.getStatus()))
                .collect(Collectors.toList());
    }

    /**
     * 权限码集合。超管返回 {@code *}。
     *
     * 停用的角色不参与：把一个人的角色停用，不该还要等他重新登录才生效，
     * 所以这里每次都重新算，不做缓存。
     */
    public Set<String> permsOf(Integer userId) {
        List<AdminRole> roles = rolesOf(userId);
        if (roles.isEmpty()) {
            return Set.of();
        }
        if (roles.stream().anyMatch(r -> SUPER.equals(r.getCode()))) {
            return Set.of(ALL);
        }
        List<Integer> roleIds = roles.stream().map(AdminRole::getId).toList();
        List<AdminRolePermission> links = rolePermMapper.selectList(Wrappers.<AdminRolePermission>lambdaQuery()
                .in(AdminRolePermission::getRoleId, roleIds));
        if (links.isEmpty()) {
            return Set.of();
        }
        List<Integer> permIds = links.stream().map(AdminRolePermission::getPermissionId).distinct().toList();
        return permMapper.selectBatchIds(permIds).stream()
                .filter(p -> Integer.valueOf(1).equals(p.getStatus()))
                .map(AdminPermission::getCode)
                .collect(Collectors.toSet());
    }

    public boolean isSuper(Integer userId) {
        return permsOf(userId).contains(ALL);
    }

    /** 实体 → 视图。口令摘要和令牌不出去 */
    public AdminDtos.AdminVO toVO(AdminUser u) {
        AdminDtos.AdminVO v = new AdminDtos.AdminVO();
        v.setId(u.getId());
        v.setUsername(u.getUsername());
        v.setDisplayName(u.getDisplayName());
        v.setStatus(u.getStatus());
        v.setRemark(u.getRemark());
        v.setLastLoginAt(u.getLastLoginAt());
        v.setCreatedAt(u.getCreatedAt());
        v.setOnline(StringUtils.hasText(u.getToken()) && Integer.valueOf(1).equals(u.getStatus()));
        List<Integer> roleIds = new ArrayList<>();
        List<String> roleNames = new ArrayList<>();
        for (AdminRole r : rolesOf(u.getId())) {
            roleIds.add(r.getId());
            roleNames.add(r.getName());
        }
        v.setRoleIds(roleIds);
        v.setRoleNames(roleNames);
        return v;
    }
}
