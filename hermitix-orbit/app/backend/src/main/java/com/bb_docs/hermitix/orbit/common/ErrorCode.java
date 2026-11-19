package com.bb_docs.hermitix.orbit.common;

/**
 * 统一错误码（与 `docs/06_接口参考/03_认证错误码.md` 一致）。
 *
 * <p>脚本返回 `context.error(code, message)` 时用这些常量；`0` 表示成功、走 `context.ok/context.page`。
 * 能否映射成 HTTP 状态见 {@link com.bb_docs.hermitix.orbit.web.RequestHandler} —— 只有「未认证 / 无权限 / 不存在」
 * 才用非 200，其余业务错误按信封约定仍是 200。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public final class ErrorCode {

    private ErrorCode() {
    }

    /** 成功 */
    public static final int OK = 0;
    /** 参数校验失败 */
    public static final int PARAM_INVALID = 1001;
    /** 未认证（令牌缺失 / 无效 / 过期） */
    public static final int UNAUTHORIZED = 1002;
    /** 已认证但无权限 */
    public static final int FORBIDDEN = 1003;
    /** 资源不存在 */
    public static final int NOT_FOUND = 1004;
    /** 资源冲突（如名称重复、版本不一致） */
    public static final int CONFLICT = 1005;
    /** 业务异常 */
    public static final int BUSINESS = 1006;
    /** 系统内部错误 */
    public static final int INTERNAL = 1007;
    /** 服务不可用（下游熔断 / 超时） */
    public static final int UNAVAILABLE = 1008;
}
