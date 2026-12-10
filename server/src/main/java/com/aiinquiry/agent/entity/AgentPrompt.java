package com.aiinquiry.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 挂在步骤下的提示词。一个步骤可以挂多条，如「系统提示词」「用户输入模板」。
 */
@Data
@TableName("agent_prompt")
public class AgentPrompt {

    @TableId(type = IdType.AUTO)
    private Integer id;

    private Integer stepId;

    /** 提示词名称 */
    private String name;

    /** 提示词内容，支持 {{占位符}} */
    private String content;

    private Integer sort;

    /** 1 启用 / 0 停用 */
    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
