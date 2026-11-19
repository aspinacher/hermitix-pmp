package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ErrorCode;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 访问日志：**每个请求一条**（成功按采样、失败一条不落），级别可配。
 *
 * <p>判据与「失败请求记录」同源——看**信封里的业务码**而非 HTTP 状态（平台把失败放在 `code != 0`，
 * 业务错多为 HTTP 200）。补上既有日志缺的**耗时 / 用户 / 来源 / UA**，且**时间与 traceId 不在此拼**
 * （由 logback 的 `%d` 与 `%X{traceId}` 提供，避免两处时间不一致）。</p>
 *
 * <p>未认证（{@link ErrorCode#UNAUTHORIZED}）是探针/掉线的预期噪音，一律不记。成功请求按
 * {@link #sample} 采样（每 N 条记 1 条；<=0 视为不记成功，只留失败）。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
public final class AccessLog {

    /** 成功请求可用的级别白名单；白名单外回落 {@link #DEFAULT_LEVEL}。 */
    private static final Set<String> LEVELS = Set.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR");

    public static final String DEFAULT_LEVEL = "INFO";
    public static final int DEFAULT_SAMPLE = 1;

    /** 请求行里的字段上限：UA / 路径由客户端控制，截断防日志被撑爆。 */
    private static final int MAX_FIELD = 200;

    private final boolean enabled;
    private final String successLevel;
    private final int sample;
    private final AtomicLong seq = new AtomicLong();

    public AccessLog(boolean enabled, String level, int sample) {
        this.enabled = enabled;
        this.successLevel = normalizeLevel(level);
        this.sample = sample;
    }

    /** 是否开启访问日志（关掉则一条不记）。 */
    public boolean enabled() {
        return enabled;
    }

    /** 本次请求的判定结果；`level == null` 表示不记。 */
    public record Decision(String level) {
        public boolean log() {
            return level != null;
        }
    }

    /**
     * 判定本次请求记不记、以及记在哪个级别（**会推进成功采样计数**，每个请求只调一次）。
     *
     * @param status HTTP 状态码
     * @param code   信封里的业务码（非 JSON 响应 / 拿不到时为 null）
     */
    public Decision decide(int status, Integer code) {
        if (!enabled) {
            return new Decision(null);
        }
        if (code != null && code == ErrorCode.UNAUTHORIZED) {
            return new Decision(null);        // 未认证：预期噪音，不记
        }
        boolean failByCode = code != null && code != ErrorCode.OK;
        boolean failByStatus = code == null && status >= 400;
        if (failByCode || failByStatus) {
            boolean server = status >= 500 || (code != null && code == ErrorCode.INTERNAL);
            return new Decision(server ? "WARN" : "INFO");
        }
        // 成功：按采样
        if (sample <= 0) {
            return new Decision(null);
        }
        if (sample > 1 && seq.incrementAndGet() % sample != 0) {
            return new Decision(null);
        }
        return new Decision(successLevel);
    }

    /** 一条访问日志的正文（时间与 traceId 由日志格式提供，见类注释）。 */
    public static String line(ServerRequest request, Map<String, Object> user, int status, Integer code,
                              long durationMs) {
        String name = user == null ? null : String.valueOf(user.get("username"));
        return "请求 " + dash(request.method) + " " + dash(truncate(request.path))
                + " status=" + status
                + " code=" + (code == null ? "-" : code)
                + " durationMs=" + durationMs
                + " user=" + dash(name)
                + " ip=" + dash(truncate(request.remoteAddress))
                + " ua=" + dash(truncate(request.header("User-Agent")));
    }

    /** 级别白名单归一：大小写不敏感，白名单外 / 空值回落默认。 */
    private static String normalizeLevel(String level) {
        if (level == null) {
            return DEFAULT_LEVEL;
        }
        String upper = level.trim().toUpperCase(Locale.ROOT);
        return LEVELS.contains(upper) ? upper : DEFAULT_LEVEL;
    }

    /** 去掉换行（防日志注入）并截断超长字段。 */
    private static String truncate(String value) {
        if (value == null) {
            return null;
        }
        String flat = field(value);
        return flat.length() <= MAX_FIELD ? flat : flat.substring(0, MAX_FIELD);
    }

    /** 去掉 CR/LF——UA、路径来自客户端，不能让它们把一行拆成多行。 */
    private static String field(String value) {
        return value == null ? null : value.replace('\r', ' ').replace('\n', ' ');
    }

    private static String dash(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }
}
