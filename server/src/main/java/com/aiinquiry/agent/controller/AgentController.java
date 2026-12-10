package com.aiinquiry.agent.controller;

import com.aiinquiry.agent.dto.AgentPreviewRequest;
import com.aiinquiry.agent.dto.AgentPreviewVO;
import com.aiinquiry.agent.dto.AgentPromptSaveRequest;
import com.aiinquiry.agent.dto.AgentPromptVO;
import com.aiinquiry.agent.dto.AgentStepSaveRequest;
import com.aiinquiry.agent.dto.AgentStepVO;
import com.aiinquiry.agent.dto.AgentVO;
import com.aiinquiry.agent.dto.AgentWorkflowSaveRequest;
import com.aiinquiry.agent.service.AgentService;
import com.aiinquiry.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Tag(name = "意图工作流",
        description = "二级意图识别到之后，系统和模型按什么顺序走。步骤固定、可开关、可改参数，每步下挂提示词。")
@RestController
@RequestMapping("/api/agents")
@RequiredArgsConstructor
public class AgentController {

    private final AgentService service;

    @Operation(summary = "固定选项", description = "三段、步骤类型、出错处理、任务完成口径。止损项的上下限写死在前端控件里。")
    @GetMapping("/options")
    public ApiResponse<Map<String, List<String>>> options() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("stages", AgentService.STAGES);
        m.put("stepTypes", AgentService.STEP_TYPES);
        m.put("failModes", AgentService.FAIL_MODES);
        m.put("exitOptions", AgentService.EXIT_OPTIONS);
        return ApiResponse.ok(m);
    }

    @Operation(summary = "取意图的工作流", description = "第一次取会自动按默认模板铺好 11 个步骤。")
    @GetMapping("/{intentId}")
    public ApiResponse<AgentVO> get(@Parameter(description = "二级意图 ID") @PathVariable Integer intentId) {
        return ApiResponse.ok(service.get(intentId));
    }

    @Operation(summary = "改工作流配置", description = "任务完成口径、最多圈数、总耗时上限、连续失败上限、启停。")
    @PutMapping("/{intentId}")
    public ApiResponse<AgentVO> save(@Parameter(description = "二级意图 ID") @PathVariable Integer intentId,
                                     @Valid @RequestBody AgentWorkflowSaveRequest req) {
        return ApiResponse.ok(service.saveWorkflow(intentId, req));
    }

    @Operation(summary = "恢复默认工作流", description = "删掉现有步骤和提示词，按模板重建，自定义内容会丢。")
    @PostMapping("/{intentId}/reset")
    public ApiResponse<AgentVO> reset(@Parameter(description = "二级意图 ID") @PathVariable Integer intentId) {
        return ApiResponse.ok(service.reset(intentId));
    }

    @Operation(summary = "修改步骤", description = "开关、类型、模型、温度、参数、出错处理。")
    @PutMapping("/steps/{stepId}")
    public ApiResponse<AgentStepVO> updateStep(@Parameter(description = "步骤 ID") @PathVariable Integer stepId,
                                               @Valid @RequestBody AgentStepSaveRequest req) {
        return ApiResponse.ok(service.updateStep(stepId, req));
    }

    @Operation(summary = "步骤试运行", description = "占位符换成示例数据后真发给模型跑一次，只展示不落库。")
    @PostMapping("/steps/{stepId}/preview")
    public ApiResponse<AgentPreviewVO> preview(@Parameter(description = "步骤 ID") @PathVariable Integer stepId,
                                               @RequestBody(required = false) AgentPreviewRequest req) {
        return ApiResponse.ok(service.preview(stepId, req));
    }

    @Operation(summary = "给步骤加提示词")
    @PostMapping("/steps/{stepId}/prompts")
    public ApiResponse<AgentPromptVO> addPrompt(@Parameter(description = "步骤 ID") @PathVariable Integer stepId,
                                                @Valid @RequestBody AgentPromptSaveRequest req) {
        return ApiResponse.ok(service.addPrompt(stepId, req));
    }

    @Operation(summary = "修改提示词")
    @PutMapping("/prompts/{promptId}")
    public ApiResponse<AgentPromptVO> updatePrompt(@Parameter(description = "提示词 ID") @PathVariable Integer promptId,
                                                   @Valid @RequestBody AgentPromptSaveRequest req) {
        return ApiResponse.ok(service.updatePrompt(promptId, req));
    }

    @Operation(summary = "删除提示词")
    @DeleteMapping("/prompts/{promptId}")
    public ApiResponse<Void> removePrompt(@Parameter(description = "提示词 ID") @PathVariable Integer promptId) {
        service.removePrompt(promptId);
        return ApiResponse.ok();
    }
}
