package com.aiinquiry.common;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** 运维用健康检查：服务活着 + 数据库能连。不对外，所以不进接口文档。 */
@Hidden
@Slf4j
@RestController
@RequestMapping("/api/health")
@RequiredArgsConstructor
public class HealthController {

    private final JdbcTemplate jdbc;

    @GetMapping
    public ApiResponse<Map<String, Object>> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("service", "ai-inquiry-server");
        m.put("time", LocalDateTime.now().toString());
        try {
            jdbc.queryForObject("select 1", Integer.class);
            m.put("db", "ok");
        } catch (Exception e) {
            // 完整堆栈打到日志，接口只返回最底层原因摘要
            log.error("数据库连通性检查失败", e);
            Throwable root = e;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            m.put("db", "fail: " + root.getClass().getSimpleName() + " - " + root.getMessage());
        }
        return ApiResponse.ok(m);
    }
}
