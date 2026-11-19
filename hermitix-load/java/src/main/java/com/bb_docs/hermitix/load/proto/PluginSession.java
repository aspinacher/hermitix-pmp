package com.bb_docs.hermitix.load.proto;

/**
 * 插件协议的会话：按虚拟用户持有，不共享。
 *
 * <p>与 Go 的 {@code pluginSession} 语义一致，差别只在语言表达：
 * <ul>
 *   <li>句柄是插件返回的不透明值，Java 侧不当结构体解释；</li>
 *   <li>会话断了<b>重连一次</b>（长连接驱动断线是常态，一断就让整个迭代
 *       失败会把结论引向"网络差"而非"SUT 慢"）；</li>
 *   <li>重连次数只给一次：目标真的挂掉时无限重试会把一个迭代拖到天荒地老，
 *       而压测要看的是"失败"这个事实；</li>
 *   <li>Close 幂等：收尾路径可能调两次，重复传同一个句柄是未定义行为。</li>
 * </ul>
 *
 * <p>线程安全：每个用户一个实例，但引擎允许"每用户一线程"下单实例跨
 * 迭代复用，所以句柄字段用 volatile。
 */
public final class PluginSession implements AutoCloseable {

    private static final int MAX_RECONNECTS = 1;

    private final DriverHandle drv;
    private final PluginDriver.SessionConfig cfg;

    /** 插件侧句柄。0 表示未建立/已归还。 */
    private volatile long handle;

    /** closed 之后不再重连：用户要的是"别发了"，不是"断了也给我续上"。 */
    private volatile boolean closed;

    public PluginSession(DriverHandle drv, PluginDriver.SessionConfig cfg) {
        this.drv = drv;
        this.cfg = cfg;
        this.handle = drv.open(cfg);
    }

    /**
     * 执行一次交互，必要时重连一次。
     *
     * <p>返回值是插件的原始响应文本（JSON 串）；解析由调用方按
     * {@code proto.Result} 的形状做——插件响应字段与 Go 的 Result 对应
     * （step / statusCode / body / err / errKind）。
     *
     * <p>空响应按"会话断了"处理：大概率是句柄失效，也可能是分配失败。
     */
    public String doOnce(String step, Object req) {
        for (int attempt = 0; ; attempt++) {
            Attempt out = sendOnce(step, req);
            if (!out.broken) {
                return out.response;
            }
            if (closed || attempt >= MAX_RECONNECTS) {
                return out.response;
            }
            reconnect();
        }
    }

    private Attempt sendOnce(String step, Object req) {
        if (handle == 0) {
            return Attempt.broken("{\"step\":\"" + jsonEsc(step)
                    + "\",\"errKind\":\"transport_error\","
                    + "\"err\":\"插件的会话未建立\"}");
        }
        try {
            String resp = drv.doOnce(handle, step, req);
            if (resp == null || resp.isEmpty()) {
                return Attempt.broken("{\"step\":\"" + jsonEsc(step)
                        + "\",\"errKind\":\"transport_error\","
                        + "\"err\":\"返回空响应（会话可能已断）\"}");
            }
            return Attempt.ok(resp);
        } catch (RuntimeException e) {
            // 调用本身炸了(段错误之类)——不重连,让上层看到异常。
            throw e;
        }
    }

    /**
     * 重连：关旧 → 开新。
     *
     * <p>顺序不能反：先开新的会在 open 失败时同时握着一个失效的旧句柄和
     * 一个空句柄，而上层只看"非 0 就算好"（Go 侧 reconnect 的同一条注释）。
     * 旧句柄必须先归还——对 TCP/WS 那是没人关的连接，每断一次漏一条，
     * 症状只在长时间跑之后才显出来。
     */
    private void reconnect() {
        dropHandle();
        try {
            this.handle = drv.open(cfg);
        } catch (RuntimeException e) {
            // open 失败就停在 0：下一次 sendOnce 会明确报"会话未建立"，
            // 而不是拿一个半失效的句柄继续发。
            this.handle = 0;
        }
    }

    private void dropHandle() {
        long h = handle;
        if (h == 0) {
            return;
        }
        handle = 0;
        drv.closeSession(h);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        dropHandle();
    }

    /** 驱动名（诊断用）。 */
    public String driverName() {
        return drv.name();
    }

    private static String jsonEsc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private record Attempt(String response, boolean broken) {
        static Attempt ok(String r) {
            return new Attempt(r, false);
        }

        static Attempt broken(String r) {
            return new Attempt(r, true);
        }
    }
}