package com.aiinquiry.flow.controller;

import com.aiinquiry.common.ApiResponse;
import com.aiinquiry.common.auth.AuthContext;
import com.aiinquiry.consult.dto.RecordDetailVO;
import com.aiinquiry.consult.dto.RecordVO;
import com.aiinquiry.consult.service.ConsultRecordService;
import com.aiinquiry.flow.dto.FlowAnswerRequest;
import com.aiinquiry.flow.dto.FlowStartRequest;
import com.aiinquiry.flow.dto.FlowVO;
import com.aiinquiry.flow.service.FlowService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 患者端的问诊接口（新流程）。
 *
 * <p>鉴权在 {@link com.aiinquiry.common.auth.WebConfig} 里整个模块圈住：
 * /api/flow/** 走患者令牌。后台调试页用的是同一套逻辑的另一份挂载点
 * （{@link FlowDebugController}，/api/flow/debug/**），走管理员令牌 ——
 * 两条链按路径彻底分开，不靠「有没有令牌」去猜这次是谁。
 *
 * <p>会话归属：开会话时记下当前账号号，之后每一次 answer / get / drop 都核一遍。
 * 光有会话 ID 不够 —— 会话 ID 会出现在链接、日志、别人的截图里，
 * 只认 ID 等于谁捡到都能接着答。
 */
@Tag(name = "问诊流程（患者端）")
@RestController
@RequestMapping("/api/flow")
@RequiredArgsConstructor
public class FlowController {

    private final FlowService service;

    private final ConsultRecordService recordService;

    @Operation(summary = "我的问诊记录", description = "只看当前账号名下的，账号号由服务端从令牌取，前端传不进来")
    @GetMapping("/mine")
    public ApiResponse<List<RecordVO>> mine(@RequestParam(required = false) Integer limit) {
        return ApiResponse.ok(recordService.mine(AuthContext.userId(), limit));
    }

    @Operation(summary = "我的问诊记录详情", description = "带 userId 校验：记录号是自增的，不校验等于全库挨个翻")
    @GetMapping("/mine/{id}")
    public ApiResponse<RecordDetailVO> myRecord(@PathVariable Long id) {
        return ApiResponse.ok(recordService.myDetail(id, AuthContext.userId()));
    }

    @Operation(summary = "开一次问诊", description = "传患者第一句话，返回这一屏（可能是追问，也可能是直答或结论）")
    @PostMapping("/start")
    public ApiResponse<FlowVO> start(@RequestBody FlowStartRequest req) {
        return ApiResponse.ok(service.start(req.getText(), AuthContext.userId(),
                req.getMemberId(), false));
    }

    @Operation(summary = "回答当前这一屏",
            description = "单选传 pick、多选传 picks；不打字点选项就传 text。每屏整份快照返回。")
    @PostMapping("/{sessionId}/answer")
    public ApiResponse<FlowVO> answer(@Parameter(description = "会话ID") @PathVariable String sessionId,
                                      @RequestBody FlowAnswerRequest req) {
        return ApiResponse.ok(service.answer(sessionId, req.getPick(), req.getPicks(),
                req.getText(), AuthContext.userId(), false));
    }

    @Operation(summary = "取当前会话快照", description = "刷新页面、切走再回来接着答都靠它")
    @GetMapping("/{sessionId}")
    public ApiResponse<FlowVO> get(@PathVariable String sessionId) {
        return ApiResponse.ok(service.get(sessionId, AuthContext.userId(), false));
    }

    @Operation(summary = "结束会话")
    @DeleteMapping("/{sessionId}")
    public ApiResponse<Void> drop(@PathVariable String sessionId) {
        service.drop(sessionId, AuthContext.userId(), false);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "绑问诊人", description = "患者说完第一句才建档，选完把档案补进已经开着的会话")
    @PostMapping("/{sessionId}/member")
    public ApiResponse<FlowVO> bindMember(@PathVariable String sessionId,
                                          @RequestBody FlowStartRequest req) {
        return ApiResponse.ok(service.bindMember(sessionId, req.getMemberId(),
                AuthContext.userId(), false));
    }
}
