package com.aiinquiry.admin.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 权限点：一个模块的一档动作。
 *
 * 只有 view / edit 两档是有意的 —— 这个后台是配置台，读写就是全部动作。
 * 再拆「审核 / 导出 / 批量」，实际没人会去配，只会在勾选面板上堆出几十个废项。
 */
@Data
@TableName("admin_permission")
public class AdminPermission {

    @TableId(type = IdType.AUTO)
    private Integer id;

    /** 模块:动作，例如 symptom:edit */
    private String code;

    private String name;

    /** 模块码，与前端菜单 index 一一对应 */
    private String module;

    /** 模块中文名，权限树按它分组 */
    private String moduleName;

    /** view / edit */
    private String action;

    private Integer sort;

    private Integer status;
}
