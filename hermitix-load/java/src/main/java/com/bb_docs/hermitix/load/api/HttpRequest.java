package com.bb_docs.hermitix.load.api;

import java.util.Map;

/** HTTP 请求。字段与 Go 版 {@code pkg/api.HttpRequest} 对齐。 */
public final class HttpRequest {

    public final String method;
    public final String url;
    public final Map<String, String> headers;
    public final String body;
    public final int timeoutMs;
    public final boolean followRedirect;

    public HttpRequest(String method, String url, Map<String, String> headers,
                       String body, int timeoutMs, boolean followRedirect) {
        this.method = method == null ? "" : method;
        this.url = url == null ? "" : url;
        this.headers = headers == null ? Map.of() : headers;
        this.body = body == null ? "" : body;
        this.timeoutMs = timeoutMs;
        this.followRedirect = followRedirect;
    }

    /** 便捷构造：默认跟随重定向、不限超时。 */
    public static HttpRequest of(String method, String url) {
        return new HttpRequest(method, url, Map.of(), "", 0, true);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String method = "GET";
        private String url = "";
        private Map<String, String> headers = Map.of();
        private String body = "";
        private int timeoutMs;
        private boolean followRedirect = true;

        public Builder method(String v) { this.method = v; return this; }
        public Builder url(String v) { this.url = v; return this; }
        public Builder header(String k, String v) {
            this.headers = new java.util.HashMap<>(this.headers);
            this.headers.put(k, v);
            return this;
        }
        public Builder body(String v) { this.body = v; return this; }
        public Builder timeoutMs(int v) { this.timeoutMs = v; return this; }
        public Builder followRedirect(boolean v) { this.followRedirect = v; return this; }

        public HttpRequest build() {
            return new HttpRequest(method, url, headers, body, timeoutMs, followRedirect);
        }
    }
}
