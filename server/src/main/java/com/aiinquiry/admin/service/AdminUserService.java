package com.aiinquiry.admin.service;

import com.aiinquiry.admin.dto.AdminDtos;
import com.aiinquiry.admin.entity.AdminRole;
import com.aiinquiry.admin.entity.AdminUser;
import com.aiinquiry.admin.entity.AdminUserRole;
import com.aiinquiry.admin.mapper.AdminRoleMapper;
import com.aiinquiry.admin.mapper.AdminUserMapper;
import com.aiinquiry.admin.mapper.AdminUserRoleMapper;
import com.aiinquiry.common.BizException;
import com.aiinquiry.patient.service.Password;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 管理员账号的增删改查。
 *
 * 三条护栏，都是为了不把自己锁在门外 —— 这类后台最常见的翻车不是被黑，
 * 而是管理员一键把自己停用了，然后只能去改数据库：
 * ① 不能停用/删除自己；
 * ② 不能把最后一个可用的超管停用或摘掉超管角色；
 * ③ 改密码时连令牌一起清掉，旧会话不会还挂在里面。
 */
@Service
@RequiredArgsConstructor
public class AdminUserService {

    private final AdminUserMapper userMapper;
    private final AdminRoleMapper roleMapper;
    private final AdminUserRoleMapper userRoleMapper;
    private final AdminAuthService authService;

    /** 列表。keyword 同时匹配账号名和显示名 */
    public List<AdminDtos.AdminVO> list(String keyword) {
        List<AdminUser> users;
        if (StringUtils.hasText(keyword)) {
            String k = keyword.trim();
            users = userMapper.selectList(Wrappers.<AdminUser>lambdaQuery()
                    .and(w -> w.like(AdminUser::getUsername, k).or().like(AdminUser::getDisplayName, k))
                    .orderByAsc(AdminUser::getId));
        } else {
            users = userMapper.selectList(Wrappers.<AdminUser>lambdaQuery().orderByAsc(AdminUser::getId));
        }
        List<AdminDtos.AdminVO> out = new ArrayList<>();
        for (AdminUser u : users) {
            out.add(authService.toVO(u));
        }
        return out;
    }

    @Transactional
    public AdminDtos.AdminVO save(AdminDtos.AdminSaveReq req, Integer id, Integer operatorId) {
        String username = req.getUsername() == null ? null : req.getUsername().trim();
        if (!StringUtils.hasText(username)) {
            throw BizException.badRequest("请填登录名");
        }
        if (!username.matches("[A-Za-z0-9_.-]{3,32}")) {
            throw BizException.badRequest("登录名只能用字母、数字、下划线、点、横线，3 到 32 位");
        }
        AdminUser same = userMapper.selectOne(Wrappers.<AdminUser>lambdaQuery()
                .eq(AdminUser::getUsername, username));
        if (same != null && !Objects.equals(same.getId(), id)) {
            throw BizException.conflict("登录名「" + username + "」已经有人在用了");
        }

        AdminUser u;
        if (id == null) {
            if (!StringUtils.hasText(req.getPassword())) {
                throw BizException.badRequest("新账号要设一个初始密码");
            }
            u = new AdminUser();
            u.setUsername(username);
        } else {
            u = userMapper.selectById(id);
            if (u == null) {
                throw BizException.notFound("账号不存在，可能已经被删了");
            }
            u.setUsername(username);
        }

        String displayName = req.getDisplayName() == null ? "" : req.getDisplayName().trim();
        u.setDisplayName(displayName.isEmpty() ? username : displayName);
        u.setRemark(req.getRemark());
        int status = req.getStatus() == null ? 1 : req.getStatus();
        if (status != 0 && status != 1) {
            throw BizException.badRequest("状态只能是启用或停用");
        }

        // 护栏①②：动自己、动最后一个超管，都要先在这里挡住
        List<Integer> roleIds = req.getRoleIds() == null ? List.of() : req.getRoleIds();
        boolean losingSuper = false;
        if (id != null) {
            boolean wasSuper = hasSuperRole(id);
            boolean willBeSuper = roleIds.stream().anyMatch(this::isSuperRoleId);
            losingSuper = wasSuper && !willBeSuper;
        }
        boolean turningOff = id != null && status == 0;

        if (id != null && id.equals(operatorId) && (turningOff || losingSuper)) {
            throw BizException.badRequest("不能把自己停用，也不能摘掉自己的超管角色 —— 否则就没人能改回来了");
        }
        if ((turningOff || losingSuper) && activeSuperCount() <= 1) {
            throw BizException.badRequest("这是最后一个可用的超级管理员，不能停用或降权");
        }

        if (StringUtils.hasText(req.getPassword())) {
            checkPassword(req.getPassword());
            u.setPasswordHash(Password.hash(req.getPassword()));
            // 改密码就强制重登：旧令牌还能用的话，改密码等于没改
            u.setToken(null);
        }
        u.setStatus(status);
        if (status == 0) {
            u.setToken(null);
        }

        if (id == null) {
            userMapper.insert(u);
        } else {
            userMapper.updateById(u);
        }

        bindRoles(u.getId(), roleIds);
        return authService.toVO(userMapper.selectById(u.getId()));
    }

    /** 重置密码：管理员忘密码时由超管代改，改完必须重新登录 */
    @Transactional
    public void resetPassword(Integer id, String raw) {
        AdminUser u = userMapper.selectById(id);
        if (u == null) {
            throw BizException.notFound("账号不存在");
        }
        checkPassword(raw);
        u.setPasswordHash(Password.hash(raw));
        u.setToken(null);
        userMapper.updateById(u);
    }

    /**
     * 停用 / 启用。
     *
     * 只做停用不做物理删除：账号行留着，将来接操作日志时「谁改的这条数据」
     * 还能对上人。真要清掉，再单独给一个删除入口。
     */
    @Transactional
    public void toggle(Integer id, Integer status, Integer operatorId) {
        if (status == null || (status != 0 && status != 1)) {
            throw BizException.badRequest("状态只能是启用或停用");
        }
        AdminUser u = userMapper.selectById(id);
        if (u == null) {
            throw BizException.notFound("账号不存在");
        }
        if (status == 0) {
            if (id.equals(operatorId)) {
                throw BizException.badRequest("不能停用自己");
            }
            if (hasSuperRole(id) && activeSuperCount() <= 1) {
                throw BizException.badRequest("这是最后一个可用的超级管理员，不能停用");
            }
        }
        u.setStatus(status);
        if (status == 0) {
            u.setToken(null);
        }
        userMapper.updateById(u);
    }

    private void bindRoles(Integer userId, List<Integer> roleIds) {
        userRoleMapper.delete(Wrappers.<AdminUserRole>lambdaQuery().eq(AdminUserRole::getUserId, userId));
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        List<Integer> valid = new ArrayList<>();
        for (Integer rid : roleIds) {
            if (rid == null || valid.contains(rid)) {
                continue;
            }
            AdminRole r = roleMapper.selectById(rid);
            if (r == null) {
                throw BizException.badRequest("角色不存在：" + rid);
            }
            valid.add(rid);
        }
        for (Integer rid : valid) {
            AdminUserRole link = new AdminUserRole();
            link.setUserId(userId);
            link.setRoleId(rid);
            userRoleMapper.insert(link);
        }
    }

    private void checkPassword(String raw) {
        if (!StringUtils.hasText(raw) || raw.length() < 8) {
            throw BizException.badRequest("密码至少 8 位");
        }
        if (raw.length() > 64) {
            throw BizException.badRequest("密码太长了，64 位以内");
        }
    }

    private boolean hasSuperRole(Integer userId) {
        AdminRole superRole = roleMapper.selectOne(Wrappers.<AdminRole>lambdaQuery()
                .eq(AdminRole::getCode, AdminAuthService.SUPER));
        if (superRole == null) {
            return false;
        }
        return userRoleMapper.selectCount(Wrappers.<AdminUserRole>lambdaQuery()
                .eq(AdminUserRole::getUserId, userId)
                .eq(AdminUserRole::getRoleId, superRole.getId())) > 0;
    }

    private boolean isSuperRoleId(Integer roleId) {
        AdminRole r = roleMapper.selectById(roleId);
        return r != null && AdminAuthService.SUPER.equals(r.getCode());
    }

    /** 还能登录的超管有几个。停用的不算，否则「停用超管」可以一路做到零个 */
    private long activeSuperCount() {
        AdminRole superRole = roleMapper.selectOne(Wrappers.<AdminRole>lambdaQuery()
                .eq(AdminRole::getCode, AdminAuthService.SUPER));
        if (superRole == null) {
            return 0;
        }
        List<Integer> userIds = userRoleMapper.selectList(Wrappers.<AdminUserRole>lambdaQuery()
                        .eq(AdminUserRole::getRoleId, superRole.getId())).stream()
                .map(AdminUserRole::getUserId).distinct().toList();
        if (userIds.isEmpty()) {
            return 0;
        }
        return userMapper.selectCount(Wrappers.<AdminUser>lambdaQuery()
                .in(AdminUser::getId, userIds)
                .eq(AdminUser::getStatus, 1));
    }
}
