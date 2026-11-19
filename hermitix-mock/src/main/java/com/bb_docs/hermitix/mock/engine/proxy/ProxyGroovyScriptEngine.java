package com.bb_docs.hermitix.mock.server.engine.proxy;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.Group;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 代理挡板专用脚本引擎。
 *
 * <p>与其它协议的差别：交易除「路由」外还带一份**上游定义**（{@code upstream} 节），
 * 决定请求被转发到哪。解析方式对齐 {@code JobGroovyScriptEngine.parseSchedule}——
 * 从 {@code createTransaction} 拿到的 config 里取协议专属节，缺项/非法时返回 null
 * （走基类的「配置无效」路径，不影响其它组）。
 *
 * <p>路由口径：代理挡板按 **method + 路径** 匹配，与 HTTP 挡板同构
 * （客户端就是在发 HTTP 请求）。未启用路径匹配的组可用通配 {@code *} 兜底。
 */
public class ProxyGroovyScriptEngine extends AbstractGroovyScriptEngine {

    private static final Logger log = LoggerFactory.getLogger(ProxyGroovyScriptEngine.class);

    public ProxyGroovyScriptEngine(String scriptRootDir) {
        super(scriptRootDir);
    }

    // ===== 全局默认（由 Starter 从 yaml 注入；只填缺省，不覆盖交易级配置） =====

    private volatile Upstream defaultUpstream;
    private volatile boolean defaultRecordEnabled = true;
    public static final long DEFAULT_MAX_FILE_BYTES = 8L * 1024 * 1024;
    public static final int DEFAULT_MAX_HISTORY_DAYS = 14;

    private volatile long defaultMaxFileBytes = DEFAULT_MAX_FILE_BYTES;
    private volatile int defaultMaxHistoryDays = DEFAULT_MAX_HISTORY_DAYS;

    public void setDefaultUpstream(Upstream upstream) {
        this.defaultUpstream = upstream;
    }

    public void setDefaultRecordEnabled(boolean enabled) {
        this.defaultRecordEnabled = enabled;
    }

    public void setDefaultRecordLimits(long maxFileBytes, int maxHistoryDays) {
        this.defaultMaxFileBytes = maxFileBytes;
        this.defaultMaxHistoryDays = maxHistoryDays;
    }

    public long getDefaultMaxFileBytes() {
        return defaultMaxFileBytes;
    }

    public int getDefaultMaxHistoryDays() {
        return defaultMaxHistoryDays;
    }

    @Override
    protected Transaction createTransaction(Group group, String txName, Path transactionDir,
                                            String mainFile, String entry, Integer cmdId,
                                            String routeKey, Integer port, Map<String, Object> config) {
        String method = str(config.get("method"), "GET");
        String path = str(config.get("path"), null);
        if (path == null || path.isBlank()) {
            log.warn("无效代理交易配置（缺少 path）: {}/{}", group.name, txName);
            return null;
        }

        Object upstreamNode = config.get("upstream");
        Upstream upstream = upstreamNode instanceof Map<?, ?> m ? parseUpstream(asMap(m)) : null;
        if (upstream == null) {
            upstream = defaultUpstream;   // 交易级没配 → 用 yaml 全局默认
        }
        if (upstream == null) {
            // 两级都没配也能当「纯观测挡板」用：不转发、只记录，脚本自行决定去向。
            // 故此处不拒绝加载，只是置 null（handler 侧据此跳过转发）。
            log.info("交易 {}/{} 未配 upstream（全局默认也没有）：按纯观测处理（只记录、不转发）",
                group.name, txName);
        }

        // 记录配置：交易级未配 → 继承 yaml 全局开关；显式配了就以交易级为准。
        Rec cfg = parseRecord(config.get("record"));
        if (cfg == Rec.OFF) {
            cfg = new Rec(defaultRecordEnabled, null);
        }

        // 拦截入口（可选）：转发前运行，可改写目标下游或短路；不配 = 无拦截。
        String intercept = str(config.get("intercept"), null);

        return new ProxyTransaction(group, txName, transactionDir, mainFile, entry,
            method, path, upstream, cfg.enabled, cfg.dir, intercept);
    }

    @Override
    protected java.util.Set<String> allowedConfigKeys() {
        return plus(java.util.Set.of("upstream", "record", "intercept"));   // 代理独有键 + 通用键（M10）
    }

    @Override
    protected boolean isRouteConflict(Transaction existing, Transaction newTx) {
        if (!(existing instanceof ProxyTransaction e) || !(newTx instanceof ProxyTransaction n)) {
            return false;
        }
        return e.method.equalsIgnoreCase(n.method) && e.path.equals(n.path);
    }

    @Override
    protected String describeRoute(Transaction tx) {
        if (tx instanceof ProxyTransaction p) {
            return p.method + " " + p.path + (p.upstream != null ? " -> " + p.upstream.describe() : " (观测)");
        }
        return String.valueOf(tx);
    }

    /**
     * 注册日志用（比 {@link #describeRoute} 多带拦截入口）：让「配了 intercept」这件事
     * 在启动时就可见——否则用户无法从日志判断拦截是否生效，只能靠抓包试。
     */
    @Override
    protected String describeRegistration(Transaction tx) {
        if (tx instanceof ProxyTransaction p) {
            return describeRoute(tx)
                + (p.hasIntercept() ? " [拦截入口: " + p.interceptMethod + "]" : " [无拦截]");
        }
        return describeRoute(tx);
    }

    // ===== 上游定义 =====

    /** 上游地址与超时。{@code scheme} 默认 http；host/port 必填；{@code trustFile} 供 https 自定义信任（PEM）。 */
    public record Upstream(String scheme, String host, int port,
                           int connectTimeoutMs, int readTimeoutMs, String trustFile) {

        /** 五参便利构造（trustFile=null = JVM 默认信任）——既有调用点零改动。 */
        public Upstream(String scheme, String host, int port,
                        int connectTimeoutMs, int readTimeoutMs) {
            this(scheme, host, port, connectTimeoutMs, readTimeoutMs, null);
        }

        /** 单个上游响应体的聚合上限（转发侧用；与挡板自身入口上限解耦）。 */
        public static final int MAX_UPSTREAM_BODY = 8 * 1024 * 1024;

        /**
         * 脚本侧工厂：按 host/port 建下游目标（scheme 默认 http、超时用默认值）。
         *
         * <p>给 Groovy 拦截脚本用——省得写五参 record。host 为 null/空或 port 越界
         * 时按「无下游」处理（转发侧据此短路）。https 用 JVM 默认信任（系统 CA）；
         * 自签/内网 CA 走 yaml 的 {@code trustFile}。
         */
        public static Upstream of(String host, int port) {
            return of(host, port, "http");
        }

        public static Upstream of(String host, int port, String scheme) {
            if (host == null || host.isBlank() || port <= 0 || port > 65535) {
                return null;   // 非法目标 = 无下游（调用方据此短路/回落）
            }
            return new Upstream(scheme != null && !scheme.isBlank() ? scheme : "http",
                host.trim(), port, DEFAULT_CONNECT_TIMEOUT_MS, DEFAULT_READ_TIMEOUT_MS, null);
        }

        /** 脚本未指定超时时用的默认值（与 yaml `defaultUpstream` 注释口径一致）。 */
        public static final int DEFAULT_CONNECT_TIMEOUT_MS = 3000;
        public static final int DEFAULT_READ_TIMEOUT_MS = 10000;

        public String describe() {
            return scheme + "://" + host + ":" + port;
        }

        public int maxBodyLength() {
            return MAX_UPSTREAM_BODY;
        }

        /** 拼出转发用的绝对路径（保留 query）。 */
        public String target(String pathAndQuery) {
            String pq = pathAndQuery != null && !pathAndQuery.isBlank() ? pathAndQuery : "/";
            if (!pq.startsWith("/")) {
                pq = "/" + pq;
            }
            return scheme + "://" + host + ":" + port + pq;
        }
    }

    /**
     * 解析 upstream 节。缺 host/port 返回 null（调用方按「无上游」处理）。
     *
     * <p>容忍 {@code host:port} 简写（{@code upstream: 10.1.2.3:8080}）与完整映射两种写法。
     */
    public static Upstream parseUpstream(Map<String, Object> node) {
        String host = str(node.get("host"), null);
        int port = -1;
        if (host != null && !host.isBlank() && host.contains(":") && node.get("port") == null) {
            // host:port 简写（注意别把 IPv6  literal 误拆——本项目不涉 IPv6 上游，先不处理）
            int i = host.lastIndexOf(':');
            String maybePort = host.substring(i + 1);
            try {
                port = Integer.parseInt(maybePort);
                host = host.substring(0, i);
            } catch (NumberFormatException ignored) {
                // 不是端口后缀，按原名当 host
            }
        }
        if (node.get("port") != null) {
            port = parseInt(node.get("port"), -1);
        }
        if (host == null || host.isBlank() || port <= 0 || port > 65535) {
            return null;
        }
        String scheme = str(node.get("scheme"), "http");
        int connect = parseInt(node.get("connectTimeoutMs"), 3000);
        int read = parseInt(node.get("readTimeoutMs"), 10000);
        String trustFile = str(node.get("trustFile"), null);   // M07：https 自定义信任（PEM），相对 CWD
        return new Upstream(scheme, host, port, connect, read, trustFile);
    }

    /** 记录配置解析结果（三级：全局默认在 starter/handler 侧叠加，这里只认交易级显式值）。 */
    record Rec(boolean enabled, String dir) {
        static final Rec OFF = new Rec(false, null);
    }

    private static Rec parseRecord(Object node) {
        if (!(node instanceof Map<?, ?> m)) {
            return Rec.OFF;
        }
        Map<String, Object> mm = asMap(m);
        boolean enabled = !Boolean.FALSE.equals(mm.get("enabled"));
        return new Rec(enabled, str(mm.get("dir"), null));
    }

    // ===== 小工具（yaml 值可能是任意标量类型，统一转） =====

    private static String str(Object v, String def) {
        if (v == null) {
            return def;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? def : s;
    }

    private static int parseInt(Object v, int def) {
        if (v == null) {
            return def;
        }
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }


    /**
     * 按 method + 路径匹配交易（代理侧路由，与 HTTP 挡板同构）。
     *
     * <p>同键多条时取 (组名, 交易名) 序最小者——与基类其它索引的确定性口径一致。
     * method 为 {@code *} 的交易作通配兜底。
     */
    public MatchResult matchRequest(String method, String path) {
        if (path == null) {
            return null;
        }
        List<ProxyTransaction> hits = new java.util.ArrayList<>();
        for (Group g : allGroups()) {
            for (Transaction t : g.transactions.values()) {
                if (t instanceof ProxyTransaction p
                    && ("*".equals(p.method) || p.method.equals(method))
                    && p.matchesPath(path)) {
                    hits.add(p);
                }
            }
        }
        if (hits.isEmpty()) {
            return null;
        }
        hits.sort(java.util.Comparator
            .comparing((ProxyTransaction p) -> p.getGroup())
            .thenComparing(Transaction::getName));
        return new MatchResult(hits.get(0), Map.of());
    }
}
