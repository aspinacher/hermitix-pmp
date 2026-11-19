package com.bb_docs.hermitix.load.api;

/** 错误分类。与 Go 版 {@code internal/metrics.ErrKind} 的六个值逐字一致。 */
public final class ErrKind {

    private ErrKind() {}

    public static final String OK = "ok";

    /** 虚拟用户 init 失败。 */
    public static final String INIT_FAILED = "init_failed";

    /** 连接失败/超时/DNS。 */
    public static final String TRANSPORT_ERROR = "transport_error";

    /** HTTP 4xx/5xx、协议解析失败。 */
    public static final String PROTOCOL_ERROR = "protocol_error";

    /** 检查点断言未通过。<b>不计入 error 率</b>，单独统计。 */
    public static final String CHECK_FAILED = "check_failed";

    /** 脚本抛出的逻辑错误。 */
    public static final String SCRIPT_ERROR = "script_error";
}
