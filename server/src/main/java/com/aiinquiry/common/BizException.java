package com.aiinquiry.common;

import lombok.Getter;

/**
 * 业务异常。httpStatus 决定 HTTP 状态码，code 是业务码。
 */
@Getter
public class BizException extends RuntimeException {

    private final int code;
    private final int httpStatus;

    public BizException(int code, int httpStatus, String msg) {
        super(msg);
        this.code = code;
        this.httpStatus = httpStatus;
    }

    /** 参数不合法 → 400 */
    public static BizException badRequest(String msg) {
        return new BizException(40000, 400, msg);
    }

    /** 唯一性冲突 → 409 */
    public static BizException conflict(String msg) {
        return new BizException(40900, 409, msg);
    }

    /** 找不到 → 404 */
    public static BizException notFound(String msg) {
        return new BizException(40400, 404, msg);
    }

    /**
     * 没带令牌 / 令牌失效 → 401。
     *
     * 前端认这个状态码，而不是认文案：文案以后要改，「需要重新登录」这几个字
     * 一改，前端就得跟着改。状态码是接口契约，文案只给人看。
     */
    public static BizException unauthorized(String msg) {
        return new BizException(40100, 401, msg);
    }

    /** 登录了，但这条数据不是你的 → 403 */
    public static BizException forbidden(String msg) {
        return new BizException(40300, 403, msg);
    }
}
