package com.bb_docs.hermitix.orbit.spi;

/**
 * **原样响应**：处理器返回它时，内核直接按 `status + contentType + body` 写回，**不套统一信封**。
 *
 * <p>给「挡板 / 桩」这类要返回**任意状态码与任意正文**的场景用——普通接口仍返回数据对象、由内核装信封
 * （`{code, message, data}`）。</p>
 *
 * <p>{@code location} 非空时额外写 `Location` 头（配合 {@link #redirect} 做 SSO 的浏览器跳转——
 * OAuth / SAML 的授权码流要把浏览器送去 / 接回外部 IdP）。</p>
 */
public record RawResponse(int status, String contentType, String body, String location) {

    /** 文本响应。 */
    public static RawResponse text(int status, String body) {
        return new RawResponse(status, "text/plain; charset=utf-8", body, null);
    }

    /** JSON 响应（正文原样写回，不做包装）。 */
    public static RawResponse json(int status, String body) {
        return new RawResponse(status, "application/json; charset=utf-8", body, null);
    }

    /** **302 重定向**到给定 URL（SSO 授权 / 回跳用）。 */
    public static RawResponse redirect(String location) {
        return new RawResponse(302, null, "", location);
    }
}
