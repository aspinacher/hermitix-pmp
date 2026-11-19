package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

/**
 * 请求地址推导（S-232 P1 分离部署）：**一处定义**——SSO 回跳与 {@code GET /api/v1/system/endpoints} 共用，
 * 避免两处各自拼 origin 漂移。
 *
 * @author aspinacher
 * @since 2026-11-13
 */
public final class Requests {

    private Requests() {
    }

    /**
     * 按请求推导后端基地址：认 {@code X-Forwarded-Proto} / {@code X-Forwarded-Host}（反代语义），
     * 缺省取 {@code Host}，再缺省 {@code localhost}。
     */
    public static String deriveBase(ScriptContext ctx) {
        String proto = first(ctx.request.header("x-forwarded-proto"), "http");
        String host = first(ctx.request.header("x-forwarded-host"), ctx.request.header("host"));
        return proto + "://" + (host == null || host.isEmpty() ? "localhost" : host);
    }

    private static String first(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }
}
