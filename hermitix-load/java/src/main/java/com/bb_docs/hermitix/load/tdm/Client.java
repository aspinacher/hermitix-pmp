package com.bb_docs.hermitix.load.tdm;

import com.bb_docs.hermitix.load.json.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TDM（测试数据管理引擎）客户端。
 *
 * <p>与 Go 版 {@code pkg/tdm.Client} 的协议逐字一致——三件事：
 * <pre>
 *   POST /api/data/acquire   {space,set,count,userId?} → {records:[{values:{}}],leaseId}
 *   POST /api/data/release   {space,leaseId}
 *   GET  /api/health         （strict 模式启动前预检）
 * </pre>
 * 共用同一套服务端接口的意义：Java 侧的压测结果才能与 Go 侧同源，
 * 否则"两版用不同的取数协议"会让数据口径在对数时就分叉。
 *
 * <p>可被多用户并发使用（无共享可变状态），与 Go 的注释一致。
 */
public final class Client {

    /** 一条测试数据。Values 而非强类型：不同数据集字段完全不同。 */
    public record Record(Map<String, String> values) {
    }

    /** 取数结果。 */
    public record AcquireResult(List<Record> records, String leaseId, long expireAt) {
    }

    private final String endpoint;
    private final String space;
    private final String token;
    private final int timeoutMs;

    public Client(String endpoint, String space, String token, int timeoutMs) {
        this.endpoint = stripSlash(endpoint == null ? "" : endpoint);
        this.space = space == null ? "" : space;
        this.token = token == null ? "" : token;
        this.timeoutMs = timeoutMs > 0 ? timeoutMs : 3000;
    }

    /**
     * 取 count 条数据。
     *
     * <p>返回里的 leaseId 是<b>租约标识</b>，未使用的数据必须靠它归还——
     * 见 {@link #release}。
     */
    public AcquireResult acquire(String set, int count, int userId) throws IOException {
        int n = count <= 0 ? 1 : count;
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("space", space);
        req.put("set", set);
        req.put("count", n);
        if (userId > 0) {
            req.put("userId", userId);
        }
        String body = post("/api/data/acquire", Json.write(req));
        Map<String, Object> obj = Json.parseObject(body);

        List<Record> records = new ArrayList<>();
        List<Object> raw = Json.arrField(obj, "records");
        if (raw != null) {
            for (Object o : raw) {
                records.add(new Record(Json.strMapField(o, "values")));
            }
        }
        String leaseId = Json.strField(obj, "leaseId", "");
        long expireAt = 0;
        Object ea = obj.get("expireAt");
        if (ea instanceof Number num) {
            expireAt = num.longValue();
        }
        return new AcquireResult(records, leaseId, expireAt);
    }

    /**
     * 归还本次租约未使用的数据。
     *
     * <p><b>必须调用</b>：未归还会让 TDM 侧数据被占满，进而其他测试取不到
     * 数据。失败只记录不阻断——归还失败的影响小于压测中断（Go 同一条）。
     */
    public void release(String leaseId) throws IOException {
        if (leaseId == null || leaseId.isEmpty()) {
            return;
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("space", space);
        req.put("leaseId", leaseId);
        post("/api/data/release", Json.write(req));
    }

    /** 探测可用性（strict 模式启动前预检）。 */
    public void ping() throws IOException {
        get("/api/health");
    }

    // ---- HTTP ----

    private String post(String path, String body) throws IOException {
        HttpURLConnection c = open(path, "POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return read(c);
    }

    private String get(String path) throws IOException {
        return read(open(path, "GET"));
    }

    private HttpURLConnection open(String path, String method) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(endpoint + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        if (!token.isEmpty()) {
            // 支持 ${ENV_VAR} 形式由场景层展开,这里只负责带上。
            c.setRequestProperty("Authorization", "Bearer " + token);
        }
        return c;
    }

    private static String read(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        InputStream in = code / 100 == 2 ? c.getInputStream() : c.getErrorStream();
        String body = "";
        if (in != null) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (code / 100 != 2) {
            throw new IOException("TDM 返回 " + code + ": " + trim(body));
        }
        return body;
    }

    private static String trim(String s) {
        String t = s.strip();
        return t.length() > 200 ? t.substring(0, 200) + "…" : t;
    }

    private static String stripSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    /** 诊断用：本次客户端连的哪个空间。 */
    public String space() {
        return space;
    }
}
