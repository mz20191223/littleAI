package com.aiinquiry.flow.controller;

import com.aiinquiry.common.ApiResponse;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 后台调试页用的同一套问诊接口。
 *
 * <p>为什么不复用 /api/flow：那边的鉴权链认的是患者令牌，配置台进来时
 * 手上只有管理员令牌，直接复用会让调试页每次都被踢去患者登录页。
 * 反过来，如果为了调试把 /api/flow 从鉴权链里摘掉，患者侧就又变成裸的 ——
 * 一个入口两种身份，早晚出事。
 *
 * <p>所以同一套逻辑挂两个挂载点：患者走 /api/flow，后台走 /api/flow/debug。
 * 后台这一条允许不带归属地看任意会话（调试就是要看别人的走法），
 * 但只有在管理员令牌有效时才进得来。
 */
@Tag(name = "问诊流程（后台调试）")
@RestController
@RequestMapping("/api/flow/debug")
@RequiredArgsConstructor
public class FlowDebugController {

    private final FlowService service;

    @Operation(summary = "开一次问诊（调试）", description = "不记患者身份，只留走法")
    @PostMapping("/start")
    public ApiResponse<FlowVO> start(@RequestBody FlowStartRequest req) {
        return ApiResponse.ok(service.start(req.getText(), null, req.getMemberId(), true));
    }

    @Operation(summary = "回答当前这一屏（调试）")
    @PostMapping("/{sessionId}/answer")
    public ApiResponse<FlowVO> answer(@Parameter(description = "会话ID") @PathVariable String sessionId,
                                      @RequestBody FlowAnswerRequest req) {
        return ApiResponse.ok(service.answer(sessionId, req.getPick(), req.getPicks(),
                req.getText(), null, true));
    }

    @Operation(summary = "取当前会话快照（调试）")
    @GetMapping("/{sessionId}")
    public ApiResponse<FlowVO> get(@PathVariable String sessionId) {
        return ApiResponse.ok(service.get(sessionId, null, true));
    }

    @Operation(summary = "结束会话（调试）")
    @DeleteMapping("/{sessionId}")
    public ApiResponse<Void> drop(@PathVariable String sessionId) {
        service.drop(sessionId, null, true);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "数据规模", description = "症状词表几条、知识库几个病，调试页开屏先看这个")
    @GetMapping("/meta")
    public ApiResponse<FlowVO.Meta> meta() {
        return ApiResponse.ok(service.meta());
    }

    @Operation(summary = "当前意图清单", description = "后台改完意图，这里能立刻看到参与判定的有哪些")
    @GetMapping("/intents")
    public ApiResponse<List<Map<String, String>>> intents() {
        return ApiResponse.ok(service.intents());
    }
}
