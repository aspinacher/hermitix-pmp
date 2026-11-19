package com.bb_docs.hermitix.load.api;

import java.time.Duration;
import java.util.Map;

/**
 * 一次交互的结果。
 *
 * 字段与 Go 版 {@code pkg/api.Result} 对齐——两版的报表与 JSON
 * 必须同构，否则阶段 3 的指标比对（docs/20 §1 阶段 3）逐字段对不上。
 */
public final class Result {

    /** 步骤名，脚本里 {@code api.http("登录", ...)} 的第一参。 */
    public final String step;

    /** HTTP 状态码；非 HTTP 协议由插件驱动自行定义口径。 */
    public final int statusCode;

    /** 响应体。 */
    public final String body;

    /** 关键响应头（非全量）。 */
    public final Map<String, String> headers;

    /**
     * 协议/传输层错误；null 表示成功。
     *
     * 分类由 {@link #errKind} 给出——<b>脚本不应自己判断 err 的类型</b>
     * 来做分支，那会让错误分类散在各处。Go 版见
     * {@code pkg/api/api.go:19} 的同一条约束。
     */
    public final Throwable err;

    /** 错误分类，六分类之一（见 {@link ErrKind}）。空/null 表示 ok。 */
    public final String errKind;

    /** 这一步的实际耗时。 */
    public final Duration duration;

    public Result(String step, int statusCode, String body,
                  Map<String, String> headers, Throwable err,
                  String errKind, Duration duration) {
        this.step = step;
        this.statusCode = statusCode;
        this.body = body;
        this.headers = headers == null ? Map.of() : headers;
        this.err = err;
        this.errKind = errKind;
        this.duration = duration;
    }

    /** 是否成功。协议错误（4xx/5xx）与传输错误都算失败。 */
    public boolean ok() {
        return err == null;
    }

    /** 构造一个成功结果。 */
    public static Result ok(String step, int statusCode, String body) {
        return new Result(step, statusCode, body, Map.of(), null,
                ErrKind.OK, Duration.ZERO);
    }

    /** 构造一个失败结果。 */
    public static Result failed(String step, Throwable err, String errKind) {
        return new Result(step, 0, "", Map.of(), err, errKind, Duration.ZERO);
    }
}
