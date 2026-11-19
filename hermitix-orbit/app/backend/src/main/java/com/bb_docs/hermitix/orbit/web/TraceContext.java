package com.bb_docs.hermitix.orbit.web;

import org.slf4j.MDC;

/**
 * 请求追踪上下文：为每个请求**由后端生成**一个 **traceId（TID）**，让「页面报错 → 复制 TID →
 * 在日志里检索定位根因」成为一条闭环。
 *
 * <p><b>TID 一律由后端生成、不沿用入站请求头</b>：TID 的意义是「这条 TID 一定能在服务端日志里查到」，
 * 若沿用客户端自带的值，客户端（浏览器）本地生成的 id 会与服务端无任何对应关系——页面显示一个查不到的
 * TID，反而误导排查。后端生成后随响应头 {@code X-Request-Id} 与错误信封回给页面，保证「页面看到的 TID」
 * 与「日志里的 TID」是同一个。客户端**不该**自造 TID。</p>
 *
 * <p>解析出的 TID 同时写进 SLF4J 的 {@link MDC}（键 {@code traceId}），日志模板里带出来即可按 TID
 * 检索；请求结束时 {@link #clear()} 清理，避免线程复用串号。</p>
 *
 * @author aspinacher
 * @since 2026-10-16
 */
public final class TraceContext {

    /** 对外约定的请求 / 响应头名。 */
    public static final String HEADER = "X-Request-Id";

    /** 日志 MDC 的键（logback 模板里用 {@code %X{traceId}} 取）。 */
    public static final String MDC_KEY = "traceId";

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private TraceContext() {
    }

    /**
     * 生成 TID 并置入当前线程的 MDC（供测试与无请求线程使用）。
     *
     * @return 本次的 TID（非空，标准 UUID）
     */
    public static String start() {
        String id = random();
        CURRENT.set(id);
        MDC.put(MDC_KEY, id);
        return id;
    }

    /** 当前线程的 TID；非请求线程（启动、调度）为 null。 */
    public static String current() {
        return CURRENT.get();
    }

    /** 请求结束清理，避免线程池复用导致 TID 串号。 */
    public static void clear() {
        CURRENT.remove();
        MDC.remove(MDC_KEY);
    }

    private static String random() {
        // 标准 UUID（36 位，带连字符）：可读、够唯一、业界通用
        return java.util.UUID.randomUUID().toString();
    }
}
