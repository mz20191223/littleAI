package com.aiinquiry.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 工作流的一步。阶段决定它在哪一段跑：入口只跑一次，循环每轮都跑，收尾在最后跑。
 */
@Data
@TableName("agent_step")
public class AgentStep {

    @TableId(type = IdType.AUTO)
    private Integer id;

    private Integer workflowId;

    /** 入口 / 循环 / 收尾 */
    private String stage;

    /** 步骤名称 */
    private String name;

    /** 模型 / 本地 / 查表 / 规则 / 输出 */
    private String stepType;

    private Integer sort;

    /** 1 启用 / 0 停用，关掉的步骤执行时跳过 */
    private Integer status;

    /** 模型名，只对「模型」类型有效 */
    private String model;

    private BigDecimal temperature;

    private Integer maxTokens;

    /** 步骤参数，JSON 文本 */
    private String params;

    /** 出错处理：中断 / 降级 */
    private String failMode;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
