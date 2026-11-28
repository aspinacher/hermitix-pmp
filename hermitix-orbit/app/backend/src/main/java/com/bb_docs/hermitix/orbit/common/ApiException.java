package com.bb_docs.hermitix.orbit.common;

/**
 * 业务异常：携带错误码与 **HTTP 状态**。
 *
 * <p>为什么带 HTTP 状态：前端要靠 `401` 区分「会话过期、回登录页」与「有登录但没权限」——
 * 把 403 当成会话过期会把用户莫名踢下线。所以不是所有错误都回 200：只有
 * **未认证 / 无权限 / 不存在** 用对应状态码，其余业务错误按信封约定仍是 200。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class ApiException extends RuntimeException {

    private final int code;
    private final int httpStatus;
    private final String errorCode;

    public ApiException(int code, String message, int httpStatus) {
        this(code, message, httpStatus, null);
    }

    public ApiException(int code, String message, int httpStatus, String errorCode) {
        super(message);
        this.code = code;
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
    }

    public int getCode() {
        return code;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /** 可选的稳定机器错误码；为空时信封保持旧形状。 */
    public String getErrorCode() {
        return errorCode;
    }

    public static ApiException unauthorized() {
        return unauthorized("未认证或登录已过期");
    }

    public static ApiException unauthorized(String message) {
        return new ApiException(ErrorCode.UNAUTHORIZED, message, 401);
    }

    public static ApiException forbidden() {
        return forbidden("无权限访问该资源");
    }

    public static ApiException forbidden(String message) {
        return new ApiException(ErrorCode.FORBIDDEN, message, 403);
    }

    public static ApiException notFound(String message) {
        return new ApiException(ErrorCode.NOT_FOUND, message, 404);
    }

    public static ApiException invalid(String message) {
        return new ApiException(ErrorCode.PARAM_INVALID, message, 200);
    }

    public static ApiException conflict(String message) {
        return new ApiException(ErrorCode.CONFLICT, message, 200);
    }

    /** HTTP 409 冲突，并携带稳定的机器错误码。 */
    public static ApiException conflict(String message, String errorCode) {
        return new ApiException(ErrorCode.CONFLICT, message, 409, errorCode);
    }

    public static ApiException business(String message) {
        return new ApiException(ErrorCode.BUSINESS, message, 200);
    }
}
