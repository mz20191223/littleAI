package com.aiinquiry.common;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import org.springframework.context.annotation.Configuration;

/**
 * 接口文档的抬头信息，显示在 /docs 页面顶部。
 */
@Configuration
@OpenAPIDefinition(
        info = @Info(
                title = "AI 中医问诊 · 后端接口",
                version = "0.0.1",
                description = "所有接口统一返回 {code, msg, data}，code=0 表示成功。"
                        + "错误码：40000 参数错 / 40400 不存在 / 40500 方法不允许 / 40900 冲突 / 50000 服务内部错误。"
        )
)
public class OpenApiConfig {
}
