package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.contract.AbstractResponseContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 代理挡板响应上下文。
 *
 * <p>脚本侧看到的语义分两半：
 * <ul>
 *   <li><b>客户端响应**（要发回去的）</b>：沿用基类的 {@code setPayload/setHeader/setStatusCode}，
 *       脚本可改写后由 Java 发回客户端；</li>
 *   <li><b>上游响应**（观测用）</b>：{@code setUpstreamStatus/UpstreamHeader/UpstreamBody}
 *       ——Java 转发成功后回填，脚本可读、可参与判定，但**不**由脚本负责发送。</li>
 * </ul>
 *
 * <p>「上游响应」与「客户端响应」分开，是为了让**转发不依赖脚本**：脚本若超时/抛异常，
 * 已拿到的上游响应仍按原样回给客户端（观测失败不等于转发失败）。
 */
public class ProxyResponseContext extends AbstractResponseContext {

    private int upstreamStatus;
    private byte[] upstreamBody;
    private final Map<String, List<String>> upstreamHeaders = new LinkedHashMap<>();
    private boolean upstreamOk;

    /** 上游是否成功返回（false = 连接失败/超时/读失败）。 */
    public boolean isUpstreamOk() {
        return upstreamOk;
    }

    public int getUpstreamStatus() {
        return upstreamStatus;
    }

    public byte[] getUpstreamBody() {
        return upstreamBody;
    }

    public String getUpstreamBodyText() {
        return upstreamBody != null ? new String(upstreamBody, java.nio.charset.StandardCharsets.UTF_8) : "";
    }

    public Map<String, List<String>> getUpstreamHeaders() {
        return upstreamHeaders;
    }

    /** 单个上游头的**首个**值（多值场景用 {@link #getUpstreamHeaders()}）。 */
    public String getUpstreamHeader(String name) {
        return upstreamHeaders.entrySet().stream()
            .filter(e -> e.getKey().equalsIgnoreCase(name))
            .map(e -> e.getValue().isEmpty() ? null : e.getValue().get(0))
            .filter(v -> v != null)
            .findFirst()
            .orElse(null);
    }

    // ===== 以下由 Java 转发侧调用，脚本只读 =====

    /**
     * 状态码/体是否被**显式**设置过（短路自答脚本、或 Java 转发侧填上游响应）。
     *
     * <p>为何需要这个标记：基类 {@code statusCode} 初值就是 200，仅凭当前值无法区分
     * 「脚本设了 200」与「没人设过」。短路自答里这个区别是要紧的——
     * 204 (No Content) 按 HTTP 规范**就是空体**，若按「体为空则补默认 200」的老判据，
     * 合法的 204 短路会被悄悄改成 200。
     */
    private boolean responseExplicit;

    /** 状态码/体是否已显式设置过（未转发路径据此决定要不要补默认值）。 */
    public boolean isResponseExplicit() {
        return responseExplicit;
    }

    /** 设置要发回客户端的状态码（Java 转发侧与拦截脚本共用）。 */
    public void setClientStatus(int status) {
        setStatusCodeValue(status);
        this.responseExplicit = true;
    }

    /** 脚本侧别名：拦截脚本短路自答时用（与 {@link #setClientStatus(int)} 等价）。 */
    public void setStatus(int status) {
        setClientStatus(status);
    }

    /**
     * 写响应体——**同时视为"显式设置过响应"**。
     *
     * <p>短路自答可能只调 {@code setPayloadText(...)} 而不设状态码（那就照基类默认 200 发），
     * 此时不能因为"没设状态码"就按未设置处理。见 {@link #isResponseExplicit()}。
     */
    @Override
    public com.bb_docs.hermitix.mock.server.contract.ResponseContext setPayload(byte[] payload) {
        this.responseExplicit = true;
        return super.setPayload(payload);
    }

    public void setUpstreamResult(int status, Map<String, List<String>> headers, byte[] body) {
        this.upstreamStatus = status;
        this.upstreamBody = body != null ? body : new byte[0];
        this.upstreamHeaders.clear();
        if (headers != null) {
            this.upstreamHeaders.putAll(headers);
        }
        this.upstreamOk = true;
    }

    public void setUpstreamFailed(String reason) {
        this.upstreamOk = false;
        this.upstreamStatus = 0;
        this.upstreamBody = new byte[0];
        this.upstreamHeaders.clear();
        if (reason != null && !reason.isBlank()) {
            this.upstreamHeaders.put("x-upstream-error", List.of(reason));
        }
    }
}
