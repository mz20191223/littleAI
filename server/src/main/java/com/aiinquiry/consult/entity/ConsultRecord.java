package com.aiinquiry.consult.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 问诊记录：一次会话一行。
 *
 * 为什么要这张表：会话本身只活在内存里，服务一重启、患者一点「重来」，
 * 这次问诊说过什么、系统怎么判的，就一条不剩。客服回溯、产品调数据都要看这些。
 *
 * 为什么整段对话存 JSON 而不拆成一条条气泡：
 * ① 后台只按会话看，没有「查某一条气泡」的需求；
 * ② 拆表之后一次问诊二十来行，量比现在大一个量级，查询还得拼回去。
 * 等以后真要做「按问句统计答过多少次」，再从 JSON 里抽数据搬表，丢不了。
 *
 * 每轮结束整体覆盖一次（按 session_id upsert），不是攒到最后一次写 ——
 * 患者问到一半关掉页面，那次记录也得留下，否则「没问完」的记录一条都不会有。
 */
@Data
@TableName("consult_record")
public class ConsultRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 会话号，跟内存里那次问诊对应 */
    private String sessionId;

    private Integer userId;

    private Integer memberId;

    /** 姓名与关系是快照：档案以后改名、删人，记录里也要看得出当时给谁看 */
    private String memberName;

    private String memberRelation;

    /** 患者第一句原话 */
    private String chiefText;

    /** 落到的症状名 */
    private String chiefSymptom;

    /** 问了几轮 */
    private Integer rounds;

    /** 为什么停：缺口清零 / 轮次用尽 / 红旗中断 */
    private String stopReason;

    private Integer done;

    private String syndromeName;

    /** 确定 / 倾向 / 候选 / 信息不足 */
    private String certainty;

    private String department;

    /** 结论整体，按出参原样存 */
    private String resultJson;

    /** 整段对话，回放用 */
    private String bubblesJson;

    /** 工作流溯源，每步一条 */
    private String tracesJson;

    /**
     * 模型往来原文：每一步发给模型的提示词、模型原始返回、耗时、本地校验结论。
     *
     * <p>为什么不跟 tracesJson 合并成一列：溯源要长期留，而这一列体积大
     * （一次问诊十几屏，每屏提示词上万字，单条记录一两百 KB），
     * 分开存才能单独清理、单独不查，列表页也不必背着它。
     *
     * <p>存原始提示词而不是摘要：排查最常遇到「候选切片到底有没有喂进去」，
     * 摘要看不出来；而提示词里是整段教材，患者端接口一律不返回这份。
     */
    private String llmJson;

    /**
     * 召回记录：每次从资料库找依据，召回池里捞到了什么、粗排怎么打的分、重排留下了哪几段。
     *
     * <p>单独一列，不和 llmJson 混：一个记「进模型之后」，一个记「进模型之前」。
     * 结论错了要看是哪一环 —— 池子里没有对的（补库）、重排把它筛掉了（改提示词）、
     * 还是模型看着原文也指认错了（换模型）。
     */
    private String ragJson;

    /**
     * 这次问诊所有模型调用的 token 合计（服务商报的数）。
     *
     * <p>落一列而不是每次现算：列表要按消耗排序看哪类问诊最贵，
     * 现算得把每条记录的 llmJson 全解析一遍。
     *
     * <p>只累加服务商真报了的（>=0）；一次都没报就是 0 —— 那说明接口没返回用量，
     * 详情页每次调用会显示「未返回」，不会假装花了 0。
     */
    private Integer tokens;

    /**
     * 会话状态存档。
     *
     * 存它是为了扛重启：会话本身活在内存里，服务一重启就全没了，
     * 患者刷新页面只会看到「这次问诊已经结束了」。有了这一列，
     * 会话不在内存时按 session_id 读回来，患者接着答就行，不用从头再讲一遍。
     *
     * 只存状态（患者说过什么、走到第几轮），不存工作流和指征表 ——
     * 配置每次重新查库，避免读到过期快照。
     */
    private String sessionJson;

    /** 进行中 / 已完成 / 患者重来 */
    private String status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
