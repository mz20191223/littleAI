package com.aiinquiry.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 意图工作流：一个二级意图一份。
 */
@Data
@TableName("agent_workflow")
public class AgentWorkflow {

    @TableId(type = IdType.AUTO)
    private Integer id;

    /** 二级意图ID */
    private Integer intentId;

    /** 循环段最多跑几圈 */
    private Integer maxRounds;

    /** 任务完成口径（业务出口），英文逗号分隔 */
    private String exitConditions;

    /** 意图未命中时回给患者的话（患者可见） */
    private String fallbackReply;

    /** 整段问诊总耗时上限（秒） */
    private Integer timeoutSeconds;

    /** 连续调用大模型失败几次就中止 */
    private Integer maxLlmFailures;

    /** 1 启用 / 0 停用 */
    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
