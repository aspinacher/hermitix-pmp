package com.bb_docs.hermitix.load.metrics;

import java.util.List;

/**
 * 错误分类。六分类，与 Go 版 {@code internal/metrics.ErrKind} 逐字一致。
 *
 * <p>这些字符串会进 JSON 报表，也进 docs/05 的错误分类表。
 * 改一个值，下游 compare.py 与历史报告就全对不上——而那不会报错，
 * 只是数字默默归到"其它"里。
 */
public final class ErrKind {

    private ErrKind() {}

    public static final String OK = "ok";
    /** 虚拟用户 init 失败。 */
    public static final String INIT_FAILED = "init_failed";
    /** 连接失败/超时/DNS。 */
    public static final String TRANSPORT_ERROR = "transport_error";
    /** HTTP 4xx/5xx、协议解析失败。 */
    public static final String PROTOCOL_ERROR = "protocol_error";
    /** 检查点断言未通过。不计入 error 率，单独统计。 */
    public static final String CHECK_FAILED = "check_failed";
    /** 脚本抛出的逻辑错误。 */
    public static final String SCRIPT_ERROR = "script_error";

    /** 全部六类，顺序稳定（报表列序依赖它）。 */
    public static final List<String> ALL = List.of(
            OK, INIT_FAILED, TRANSPORT_ERROR, PROTOCOL_ERROR, CHECK_FAILED, SCRIPT_ERROR);
}
