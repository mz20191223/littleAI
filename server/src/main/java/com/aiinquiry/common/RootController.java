package com.aiinquiry.common;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * 根路径只做跳转：打开 http://127.0.0.1:8080 直接进接口文档。
 *
 * 这里不放业务接口。以后前端做出来了，根路径归前端（Nginx 反代），
 * 这个跳转只在开发期有用，届时删掉即可。
 */
@Hidden
@RestController
public class RootController {

    @GetMapping("/")
    public void root(HttpServletResponse response) throws IOException {
        response.sendRedirect("/docs");
    }
}
