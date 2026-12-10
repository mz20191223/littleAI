package com.aiinquiry.admin.service;

import com.aiinquiry.admin.dto.AdminDtos;
import com.aiinquiry.admin.entity.AdminPermission;
import com.aiinquiry.admin.entity.AdminRole;
import com.aiinquiry.admin.entity.AdminRolePermission;
import com.aiinquiry.admin.entity.AdminUserRole;
import com.aiinquiry.admin.mapper.AdminPermissionMapper;
import com.aiinquiry.admin.mapper.AdminRoleMapper;
import com.aiinquiry.admin.mapper.AdminRolePermissionMapper;
import com.aiinquiry.admin.mapper.AdminUserRoleMapper;
import com.aiinquiry.common.BizException;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 角色与权限配置。
 *
 * 权限点不在这里维护，只做「给角色勾哪些」。权限点是跟代码走的 ——
 * 加一个模块就要在拦截器里加一条路径映射，光在页面加一条权限码不会让接口被拦住，
 * 那种「配了但没生效」比没配更危险。
 */
@Service
@RequiredArgsConstructor
public class AdminRoleService {

    private final AdminRoleMapper roleMapper;
    private final AdminUserRoleMapper userRoleMapper;
    private final AdminRolePermissionMapper rolePermMapper;
    private final AdminPermissionMapper permMapper;

    public List<AdminDtos.RoleVO> list() {
        List<AdminRole> roles = roleMapper.selectList(Wrappers.<AdminRole>lambdaQuery()
                .orderByAsc(AdminRole::getId));
        List<AdminDtos.RoleVO> out = new ArrayList<>();
        for (AdminRole r : roles) {
            out.add(toVO(r));
        }
        return out;
    }

    /**
     * 新增或编辑角色。permIds 一起提交 —— 先存角色再去另一个地方勾权限，
     * 中间漏点一步就得到一个「存在但什么都不能做」的空角色。
     */
    @Transactional
    public AdminDtos.RoleVO save(AdminDtos.RoleSaveReq req, Integer id) {
        String name = req.getName() == null ? null : req.getName().trim();
        if (!StringUtils.hasText(name)) {
            throw BizException.badRequest("请填角色名称");
        }
        String code = req.getCode() == null ? null : req.getCode().trim().toUpperCase();
        if (!StringUtils.hasText(code)) {
            throw BizException.badRequest("请填角色码");
        }
        if (!code.matches("[A-Z0-9_]{2,32}")) {
            throw BizException.badRequest("角色码用大写字母、数字、下划线，2 到 32 位");
        }
        if (AdminAuthService.SUPER.equals(code) && (id == null || !AdminAuthService.SUPER.equals(roleById(id).getCode()))) {
            throw BizException.badRequest("SUPER_ADMIN 是内置角色码，不能占用来建新角色");
        }

        AdminRole same = roleMapper.selectOne(Wrappers.<AdminRole>lambdaQuery().eq(AdminRole::getCode, code));
        if (same != null && !Objects.equals(same.getId(), id)) {
            throw BizException.conflict("角色码「" + code + "」已经存在");
        }

        AdminRole r;
        if (id == null) {
            r = new AdminRole();
            r.setBuiltin(0);
        } else {
            r = roleById(id);
            if (Integer.valueOf(1).equals(r.getBuiltin()) && !AdminAuthService.SUPER.equals(r.getCode())) {
                throw BizException.badRequest("内置角色不能修改");
            }
            if (Integer.valueOf(1).equals(r.getBuiltin())) {
                // 超管角色只允许改显示名和备注，码和权限是写死在代码里的
                r.setName(name);
                r.setRemark(req.getRemark());
                roleMapper.updateById(r);
                return toVO(roleById(id));
            }
        }
        r.setCode(code);
        r.setName(name);
        r.setRemark(req.getRemark());
        int status = req.getStatus() == null ? 1 : req.getStatus();
        r.setStatus(status == 0 ? 0 : 1);

        if (id == null) {
            roleMapper.insert(r);
        } else {
            roleMapper.updateById(r);
        }
        grant(r.getId(), req.getPermIds());
        return toVO(roleById(r.getId()));
    }

    /** 删除角色。内置角色、还有人在用的，都挡住 */
    @Transactional
    public void remove(Integer id) {
        AdminRole r = roleById(id);
        if (Integer.valueOf(1).equals(r.getBuiltin())) {
            throw BizException.badRequest("内置角色不能删除");
        }
        long used = userRoleMapper.selectCount(Wrappers.<AdminUserRole>lambdaQuery()
                .eq(AdminUserRole::getRoleId, id));
        if (used > 0) {
            throw BizException.badRequest("还有 " + used + " 个管理员在用这个角色，先把他们换到别的角色");
        }
        rolePermMapper.delete(Wrappers.<AdminRolePermission>lambdaQuery()
                .eq(AdminRolePermission::getRoleId, id));
        roleMapper.deleteById(id);
    }

    /** 权限树：按模块分组，给角色编辑页的勾选面板用 */
    public List<AdminDtos.PermGroup> permGroups() {
        List<AdminPermission> perms = permMapper.selectList(Wrappers.<AdminPermission>lambdaQuery()
                .eq(AdminPermission::getStatus, 1)
                .orderByAsc(AdminPermission::getSort));
        Map<String, AdminDtos.PermGroup> map = new LinkedHashMap<>();
        for (AdminPermission p : perms) {
            AdminDtos.PermGroup g = map.computeIfAbsent(p.getModule(), k -> {
                AdminDtos.PermGroup ng = new AdminDtos.PermGroup();
                ng.setModule(p.getModule());
                ng.setModuleName(p.getModuleName());
                return ng;
            });
            AdminDtos.PermGroup.Item it = new AdminDtos.PermGroup.Item();
            it.setId(p.getId());
            it.setCode(p.getCode());
            it.setName(p.getName());
            it.setAction(p.getAction());
            g.getItems().add(it);
        }
        return new ArrayList<>(map.values());
    }

    private void grant(Integer roleId, List<Integer> permIds) {
        rolePermMapper.delete(Wrappers.<AdminRolePermission>lambdaQuery()
                .eq(AdminRolePermission::getRoleId, roleId));
        if (permIds == null) {
            return;
        }
        for (Integer pid : permIds.stream().distinct().toList()) {
            if (pid == null || permMapper.selectById(pid) == null) {
                continue;
            }
            AdminRolePermission link = new AdminRolePermission();
            link.setRoleId(roleId);
            link.setPermissionId(pid);
            rolePermMapper.insert(link);
        }
    }

    private AdminRole roleById(Integer id) {
        AdminRole r = roleMapper.selectById(id);
        if (r == null) {
            throw BizException.notFound("角色不存在");
        }
        return r;
    }

    private AdminDtos.RoleVO toVO(AdminRole r) {
        AdminDtos.RoleVO v = new AdminDtos.RoleVO();
        v.setId(r.getId());
        v.setCode(r.getCode());
        v.setName(r.getName());
        v.setRemark(r.getRemark());
        v.setBuiltin(r.getBuiltin());
        v.setStatus(r.getStatus());
        v.setUserCount(Math.toIntExact(userRoleMapper.selectCount(Wrappers.<AdminUserRole>lambdaQuery()
                .eq(AdminUserRole::getRoleId, r.getId()))));
        if (AdminAuthService.SUPER.equals(r.getCode())) {
            // 超管不落关联表，权限是代码给的。前端要知道「这是全选且不能改」
            v.setPermIds(List.of());
        } else {
            v.setPermIds(rolePermMapper.selectList(Wrappers.<AdminRolePermission>lambdaQuery()
                            .eq(AdminRolePermission::getRoleId, r.getId())).stream()
                    .map(AdminRolePermission::getPermissionId).toList());
        }
        return v;
    }
}
