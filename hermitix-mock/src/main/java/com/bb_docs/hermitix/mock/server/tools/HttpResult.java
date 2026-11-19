package com.bb_docs.hermitix.mock.server.tools;

import java.util.List;
import java.util.Map;

/**
 * 出站 HTTP 调用结果（{@link HttpOut} 的返回值）。
 *
 * <p>用**公开 final 字段**（而非 getter）：Groovy 脚本里 {@code result.status} /
 * {@code result.body} 直接可读，最省心。
 */
public final class HttpResult {

    /** HTTP 状态码。 */
    public final int status;
    /** 响应体文本（UTF-8）。 */
    public final String body;
    /** 响应头（同名取首值，键小写）。 */
    public final Map<String, String> headers;

    HttpResult(int status, String body, Map<String, String> headers) {
        this.status = status;
        this.body = body;
        this.headers = headers == null ? Map.of() : headers;
    }

    /** 是否 2xx。 */
    public boolean isOk() {
        return status >= 200 && status < 300;
    }

    /** 取响应头（键不区分大小写）。 */
    public String header(String name) {
        if (name == null) {
            return null;
        }
        String direct = headers.get(name.toLowerCase(java.util.Locale.ROOT));
        if (direct != null) {
            return direct;
        }
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    /** 供内部构造头表用：把多值头取首值。 */
    static Map<String, String> firstValues(Map<String, List<String>> raw) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : raw.entrySet()) {
            if (e.getValue() != null && !e.getValue().isEmpty()) {
                out.put(e.getKey().toLowerCase(java.util.Locale.ROOT), e.getValue().get(0));
            }
        }
        return out;
    }

    @Override
    public String toString() {
        return "HttpResult{status=" + status + ", body=" + (body == null ? "" : body)
            + ", headers=" + headers.size() + "}";
    }
}
