package com.bb_docs.hermitix.load.httpplugin;

import com.bb_docs.hermitix.load.api.ErrKind;
import com.bb_docs.hermitix.load.api.HttpRequest;
import com.bb_docs.hermitix.load.api.Result;
import com.bb_docs.hermitix.load.httpdriver.Session;
import com.bb_docs.hermitix.load.json.Json;
import com.bb_docs.hermitix.load.proto.spi.DriverSpi;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 首方 Web HTTP/HTML 插件（jar 形态，P0 迁移样板，驱动名 web-http）。
 *
 * <p>包装 httpdriver.Session（jar 自带副本，经隔离加载器加载），
 * 语义与内置 HTTP 驱动逐字一致：4xx/5xx 归 protocol_error、
 * 连接失败/超时归 transport_error、类型/URL 问题归 script_error。
 *
 * <p>请求报文（脚本 api.send 的 Map）：method / url / headers / body /
 * timeoutMs / followRedirect——与 api.HttpRequest 字段同名；
 * 缺 method 按 GET，缺 url 按 script_error 上报（不静默发空请求）。
 *
 * <p>响应 JSON：step / statusCode / body / err / errKind——与 C ABI 契约
 * 同形（DriverJson.parse 消费）；err 缺省表示成功。
 */
public final class HttpSpiImpl implements DriverSpi {

    private static final class S {
        final Session session;

        S(Session session) {
            this.session = session;
        }
    }

    private final AtomicInteger seq = new AtomicInteger();

    @Override
    public int abiVersion() {
        return ABI_VERSION;
    }

    @Override
    public String name() {
        return "web-http";
    }

    @Override
    public Object open(SpiConfig cfg) {
        int connectMs = intOpt(cfg.options.get("connectTimeoutMs"), 5000);
        int requestMs = cfg.timeoutMs > 0 ? cfg.timeoutMs
                : intOpt(cfg.options.get("requestTimeoutMs"), 30000);
        return new S(new Session(seq.incrementAndGet(),
                Duration.ofMillis(connectMs), Duration.ofMillis(requestMs)));
    }

    @Override
    public String doOnce(Object session, String step, Object req) {
        S s = (S) session;
        Map<?, ?> m = req instanceof Map<?, ?> mm ? mm : Map.of();
        if (str(m.get("url"), "").isBlank()) {
            return Json.write(Map.of(
                    "step", step,
                    "statusCode", 0,
                    "body", "",
                    "err", "请求缺 url（脚本报文必须有 url 字段）",
                    "durationMs", 0,
                    "errKind", ErrKind.SCRIPT_ERROR));
        }
        Result out = s.session.execute(step, toRequest(m));
        return toJson(out);
    }

    @Override
    public void close(Object session) {
        ((S) session).session.close();
    }

    // ---- 适配：脚本报文 Map 转 api.HttpRequest（字段同名，缺项回落） ----

    private static HttpRequest toRequest(Map<?, ?> m) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (m.get("headers") instanceof Map<?, ?> hm) {
            for (Map.Entry<?, ?> e : hm.entrySet()) {
                headers.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
            }
        }
        boolean follow = !(m.get("followRedirect") instanceof Boolean b) || b;
        return new HttpRequest(
                str(m.get("method"), "GET"),
                str(m.get("url"), ""),
                headers,
                str(m.get("body"), ""),
                intOpt(m.get("timeoutMs"), 0),
                follow);
    }

    /** 插件响应 JSON：与 C ABI 契约同形；err 只在失败时出现。 */
    private static String toJson(Result r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("step", r.step);
        m.put("statusCode", r.statusCode);
        m.put("body", r.body);
        if (r.err != null) {
            m.put("err", r.err.getMessage() == null ? r.err.toString() : r.err.getMessage());
        }
        m.put("errKind", r.errKind == null ? "" : r.errKind);
        // 自报耗时:宿主据此还原 netMs 样本(不报则宿主用自己的实测兜底)。
        m.put("durationMs", r.duration == null ? 0 : Math.max(0L, r.duration.toMillis()));
        return Json.write(m);
    }

    private static String str(Object v, String def) {
        return v == null ? def : String.valueOf(v);
    }

    private static int intOpt(Object v, int def) {
        if (v instanceof Number n) {
            return n.intValue();
        }
        try {
            return v == null ? def : Integer.parseInt(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}