package com.aiinquiry.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 统一异常出口。
 *
 * 原则：能归类的异常必须给出准确的 HTTP 状态和可读原因，只有真正预料不到的才落到 500。
 * 之前所有异常都兜成 50000「服务内部错误」，前端分不清是自己传错还是服务挂了，
 * 排查时也看不到是哪一类问题——这是这次补的分类。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 业务规则拦截：带明确的 code 和 HTTP 状态 */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBiz(BizException e) {
        log.warn("业务异常: code={}, msg={}", e.getCode(), e.getMessage());
        return ResponseEntity.status(e.getHttpStatus())
                .body(ApiResponse.fail(e.getCode(), e.getMessage()));
    }

    /** 请求体字段校验失败（@Valid） */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValid(MethodArgumentNotValidException e) {
        FieldError fe = e.getBindingResult().getFieldError();
        String msg = fe == null ? "参数不合法" : fe.getDefaultMessage();
        log.warn("参数校验失败: {}", msg);
        return ResponseEntity.status(400).body(ApiResponse.fail(40000, msg));
    }

    /** 查询参数类型不对，如 ?level=abc 要求整数 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        Class<?> need = e.getRequiredType();
        String msg = "参数 " + e.getName() + " 类型不对"
                + (need == null ? "" : "，应为 " + need.getSimpleName());
        log.warn("参数类型错误: {}", msg);
        return ResponseEntity.status(400).body(ApiResponse.fail(40000, msg));
    }

    /** 缺少必填的查询参数 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParam(MissingServletRequestParameterException e) {
        String msg = "缺少必填参数 " + e.getParameterName();
        log.warn(msg);
        return ResponseEntity.status(400).body(ApiResponse.fail(40000, msg));
    }

    /** 请求体不是合法 JSON，或字段类型对不上 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotReadable(HttpMessageNotReadableException e) {
        log.warn("请求体解析失败: {}", e.getMessage());
        return ResponseEntity.status(400)
                .body(ApiResponse.fail(40000, "请求体不是合法 JSON，或字段类型不对"));
    }

    /** 上传文件超过限额。不能让它落到「服务内部错误」，用户看不出该怎么办 */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleTooLarge(MaxUploadSizeExceededException e) {
        String msg = "文件太大了，单个文件上限 120MB。再大请先按章节拆开再传";
        log.warn("上传超限: {}", e.getMessage());
        return ResponseEntity.status(413).body(ApiResponse.fail(41300, msg));
    }

    /** 路径不存在 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(NoResourceFoundException e) {
        String msg = "接口不存在: /" + e.getResourcePath();
        log.warn(msg);
        return ResponseEntity.status(404).body(ApiResponse.fail(40400, msg));
    }

    /** 路径存在但方法不允许，比如对只支持 PUT/DELETE 的地址发 GET */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethod(HttpRequestMethodNotSupportedException e) {
        String msg = "该接口不支持 " + e.getMethod() + " 方法，支持: "
                + String.join(", ", e.getSupportedMethods() == null ? new String[0] : e.getSupportedMethods());
        log.warn(msg);
        return ResponseEntity.status(405).body(ApiResponse.fail(40500, msg));
    }

    /** 真正的未预期异常：必须打堆栈，否则线上只能看到一句「服务内部错误」 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleOther(Exception e) {
        log.error("未预期异常", e);
        return ResponseEntity.status(500).body(ApiResponse.fail(50000, "服务内部错误"));
    }
}
