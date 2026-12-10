package com.aiinquiry.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 系统配置：只存纯文本正文（协议、政策这类），按空行分段。
 * 单独一栏 mediumtext，是因为这些正文会很长，且要能在后台直接改，不必发版。
 */
@Data
@TableName("sys_config")
// 给小程序用的精简副本里 remark 是 null，别让 null 键跟着出现在返回值里
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SysConfig {

    @TableId(type = IdType.AUTO)
    private Integer id;

    /** 键，程序里按它取，如 user_agreement。一旦被引用就不许改 */
    private String configKey;

    /** 后台显示名，同时当弹层标题用 */
    private String configName;

    /** 正文 */
    private String configValue;

    /** 这栏是干什么的，内部备注 */
    private String remark;

    private LocalDateTime updatedAt;
}
