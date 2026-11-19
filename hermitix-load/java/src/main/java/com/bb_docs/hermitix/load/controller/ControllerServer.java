package com.bb_docs.hermitix.load.controller;

import com.bb_docs.hermitix.load.json.Json;

import java.net.InetSocketAddress;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Controller 服务端：六端点对齐 Go 版 {@code internal/controller.Server}
 * （路径常量逐字一致，Rust 代理无需区分）。
 *
 * <pre>
 *   POST /api/agent/register   注册（算力申报）
 *   POST /api/agent/poll       轮询任务/停止位
 *   POST /api/agent/heartbeat  心跳（在途用户数）
 *   POST /api/agent/metrics    指标批量上报
 *   POST /api/agent/events     事件（任务开始/失败/结束）
 *   POST /api/agent/logs       日志旁路
 * </pre>
 *
 * <p><b>分片</b>：StartScenario 时按各代理 CPU 算力比例切用户数
 * （Go 的 M2 验收：4:12 核分 100:300 用户）。每代理一个任务队列——
 * poll 时取走自己的。
 *
 * <p><b>鉴权</b>：一期沿用 Bearer Token（Go 同语义：token 配置为空时
 * 不校验，方便本机联调）。
 */
public final class ControllerServer {

    private static final Logger LOG = LoggerFactory.getLogger(ControllerServer.class);
    /** 分片任务。 */
    /**
     * 分片任务（§3 record：不可变值对象；payloadFor 生成下发报文）。
     * 只在 Controller 内部流转，字段读取走访问器。
     */
    public record ShardedTask(String scenarioId, String scenario, int users, int tps,
                              long startAt, int durationSec) {

        /** 按 agentId 留任务（poll 时取走）。 */
        Map<String, Object> payloadFor(String agentId) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("scenarioId", scenarioId());
            m.put("scenario", scenario());
            m.put("users", users());
            m.put("tps", tps());
            m.put("startAt", startAt());
            m.put("durationSec", durationSec());
            return m;
        }
    }

    private final Registry registry = new Registry();
    private final Aggregator aggregator = new Aggregator();
    /** 事件流(最近 200 条,环形丢弃最旧——诊断与管控台展示用)。 */
    private final java.util.Deque<Map<String, Object>> events =
            new java.util.concurrent.ConcurrentLinkedDeque<>();
    private static final int MAX_EVENTS = 200;

    private final Map<String, ShardedTask> pendingTasks = new LinkedHashMap<>();
    private final Object taskLock = new Object();
    private final String token;

    private EventLoopGroup boss;
    private EventLoopGroup worker;
    private Channel channel;
    /** 业务处理池(虚拟线程/任务,规范 §3/§4):JSON 合并与分片不能上 EventLoop。 */
    private java.util.concurrent.ExecutorService business;
    private int port;

    public ControllerServer(String token) {
        this.token = token == null ? "" : token;
    }

    /**
     * 启动服务端。
     *
     * @param port 0 = 随机可用
     */
    public void start(int port) {
        boss = new NioEventLoopGroup(1);
        worker = new NioEventLoopGroup(
                Math.min(4, Runtime.getRuntime().availableProcessors()));
        business = Executors.newVirtualThreadPerTaskExecutor();
        ServerBootstrap b = new ServerBootstrap()
                .group(boss, worker)
                .channel(NioServerSocketChannel.class)
                .childOption(ChannelOption.TCP_NODELAY, true)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline().addLast(
                                new HttpServerCodec(),
                                new HttpObjectAggregator(4 * 1024 * 1024),
                                new ControllerHttpHandler());
                    }
                });
        channel = b.bind("0.0.0.0", port).syncUninterruptibly().channel();
        this.port = ((InetSocketAddress) channel.localAddress()).getPort();

        // 掉线剔除后台线程（不在请求路径上做——Go 的同一条决策）。
        Thread reaper = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    return;
                }
                for (String id : registry.reap()) {
                    LOG.info("代理掉线剔除: {}", id);
                }
            }
        }, "controller-reaper");
        reaper.setDaemon(true);
        reaper.start();
        LOG.info("Controller 已启动: 端口 {}", this.port);
    }

    /**
     * 停机(与 EngineServer 同一纪律,hermitix-mock ADR D6):
     * close 与两组 shutdown 都同步排空,快速重启不再撞端口。
     */
    public void stop() {
        if (channel != null) {
            channel.close().syncUninterruptibly();
            channel = null;
        }
        if (boss != null) {
            boss.shutdownGracefully(100, 1000, java.util.concurrent.TimeUnit.MILLISECONDS)
                    .syncUninterruptibly();
            worker.shutdownGracefully(100, 1000, java.util.concurrent.TimeUnit.MILLISECONDS)
                    .syncUninterruptibly();
        }
        if (business != null) {
            business.shutdown();
        }
        LOG.info("Controller 已停止(端口 {} 已释放)", port);
    }

    public int port() {
        return port;
    }

    /**
     * 启动一轮分布式压测：把场景按算力比例分片给全部活跃代理。
     *
     * @return 各代理分到的用户数（id → users）
     */
    public Map<String, Integer> startScenario(String scenarioId, String scenario,
                                              int totalUsers, int totalTps,
                                              int durationSec) {
        var live = registry.live();
        if (live.isEmpty()) {
            throw new IllegalStateException("没有活跃代理——先启动 agent-rs 并注册");
        }
        int totalCpus = live.stream().mapToInt(a -> a.cpus).sum();
        long startAt = System.currentTimeMillis();

        Map<String, Integer> split = new LinkedHashMap<>();
        List<ShardedTask> tasks = new ArrayList<>();
        int assigned = 0;
        for (int i = 0; i < live.size(); i++) {
            var a = live.get(i);
            int users;
            if (i == live.size() - 1) {
                users = totalUsers - assigned; // 最后一家兜余数
            } else {
                users = (int) Math.round((double) totalUsers * a.cpus / totalCpus);
                assigned += users;
            }
            split.put(a.id, users);
            tasks.add(new ShardedTask(scenarioId, scenario, users, totalTps,
                    startAt, durationSec));
        }
        synchronized (taskLock) {
            for (int i = 0; i < live.size(); i++) {
                pendingTasks.put(live.get(i).id, tasks.get(i));
            }
        }
        return split;
    }

    /** 汇聚快照（桌面/CLI 的分布式报表数据源）。 */
    public Aggregator aggregator() {
        return aggregator;
    }

    // ---- 请求分发 ----

    /** 请求入口(Netty):路径分流 + 鉴权 + 业务投虚拟线程(规范 §4:不阻塞 EventLoop)。 */
    private final class ControllerHttpHandler
            extends SimpleChannelInboundHandler<FullHttpRequest> {

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) {
            String uri = req.uri();
            int q = uri.indexOf('?');
            // 单赋值(事实最终):lambda 里要用,不能先声明再重赋值。
            String path = q >= 0 ? uri.substring(0, q) : uri;
            String query = q >= 0 ? uri.substring(q + 1) : "";
            String body = req.content().toString(StandardCharsets.UTF_8);
            boolean keepAlive = HttpUtil.isKeepAlive(req);
            String auth = req.headers().get(HttpHeaderNames.AUTHORIZATION);
            business.execute(() -> {
                // traceId(统一规范 §2/§3):每请求一个短 id;虚拟线程一请求
                // 一根,线程消亡即清除。
                MDC.put("traceId", "c" + Long.toString(System.currentTimeMillis(), 36));
                try {
                    if (path.startsWith("/api/agent/")) {
                        // 鉴权:token 非空时全部 agent 端点要求 Bearer(Go 同语义:
                        // token 配置为空时不校验,方便本机联调)。
                        if (!token.isEmpty()
                                && !(auth != null && auth.equals("Bearer " + token))) {
                            respond(ctx, keepAlive, HttpResponseStatus.UNAUTHORIZED,
                                    "{\"error\":\"token 不匹配\"}");
                            return;
                        }
                        String resp;
                        int code = 200;
                        try {
                            Map<String, Object> reqBody = body.isBlank()
                                    ? Map.of() : Json.parseObject(body);
                            resp = switch (path) {
                                case "/api/agent/register" -> register(reqBody);
                                case "/api/agent/poll" -> poll(reqBody);
                                case "/api/agent/heartbeat" -> heartbeat(reqBody);
                                case "/api/agent/metrics" -> metrics(reqBody);
                                case "/api/agent/events" -> events(reqBody);
                                case "/api/agent/logs" -> "{\"ok\":true}";
                                default -> "{\"error\":\"未知接口: " + path + "\"}";
                            };
                        } catch (Exception e) {
                            code = 500;
                            String msg = e.getMessage() == null
                                    ? e.getClass().getSimpleName() : e.getMessage();
                            resp = "{\"error\":\"" + msg.replace("\"", "'") + "\"}";
                        }
                        respond(ctx, keepAlive, HttpResponseStatus.valueOf(code), resp);
                        return;
                    }
                    // 管理端点(管控台/桌面/CLI):无鉴权(与旧 per-context 行为一致)。
                    switch (path) {
                        case "/api/controller/metrics" ->
                                respond(ctx, keepAlive, HttpResponseStatus.OK,
                                        controllerMetrics(query));
                        case "/api/controller/report" ->
                                respond(ctx, keepAlive, HttpResponseStatus.OK,
                                        controllerReport(query));
                        case "/api/controller/agents" ->
                                respond(ctx, keepAlive, HttpResponseStatus.OK,
                                        Json.write(Map.of("agents", registry.view())));
                        case "/api/controller/events" ->
                                respond(ctx, keepAlive, HttpResponseStatus.OK,
                                        Json.write(Map.of("events", recentEvents())));
                        case "/api/controller/start" ->
                                respond(ctx, keepAlive, HttpResponseStatus.OK,
                                        controllerStart(body));
                        default ->
                                respond(ctx, keepAlive, HttpResponseStatus.NOT_FOUND,
                                        "{\"error\":\"未知接口: " + path + "\"}");
                    }
                } finally {
                    MDC.clear();
                }
            });
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            LOG.debug("连接异常(客户端断开属正常): {}", String.valueOf(cause));
            ctx.close();
        }
    }

    /** 汇聚指标查询(管控台/报表):scenarioId 取 query 原文——与旧 context 行为一致。 */
    private String controllerMetrics(String scenarioId) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String sid : aggregator.scenarios()) {
            var b = aggregator.snapshot(sid);
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("iterations", b.iterations.get());
            one.put("errorRate", b.errorRate());
            one.put("gaps", aggregator.gaps(sid));
            out.put(sid, one);
        }
        if (!scenarioId.isEmpty() && out.containsKey(scenarioId)) {
            return Json.write(Map.of("scenarioId", scenarioId,
                    "metrics", out.get(scenarioId)));
        }
        return Json.write(out);
    }

    /** 分布式终局报表:汇聚快照渲染成终端报表文本(桌面/CLI 直接显示)。 */
    private String controllerReport(String scenarioId) {
        String resp;
        try {
            var b = aggregator.snapshot(scenarioId);
            if (b == null) {
                resp = "{\"error\":\"场景 " + scenarioId + " 无汇聚数据\"}";
            } else {
                Long started = aggregator.startedAt(scenarioId);
                var elapsed = java.time.Duration.ofMillis(started == null
                        ? 0 : System.currentTimeMillis() - started);
                var snap = com.bb_docs.hermitix.load.reporter.TerminalReport.snapshotOf(
                        b, elapsed, 0, 0);
                resp = Json.write(Map.of("report",
                        com.bb_docs.hermitix.load.reporter.TerminalReport.renderFinal(
                                snap, List.of())));
            }
        } catch (Exception e) {
            resp = "{\"error\":\"" + e.getMessage() + "\"}";
        }
        return resp;
    }

    /** 启动分布式压测的管理入口(桌面/CLI 调):200 回包,错误在 body 里(与旧行为一致)。 */
    private String controllerStart(String body) {
        String resp;
        try {
            Map<String, Object> req = Json.parseObject(body);
            String scenario = Json.strField(req, "scenario", "");
            if (scenario.isBlank()) {
                throw new IllegalArgumentException("缺少 scenario(场景 YAML 原文)");
            }
            String scenarioId = "s" + System.currentTimeMillis();
            int users = intField(req, "users");
            int tps = intField(req, "tps");
            int dur = intField(req, "durationSec");
            var split = startScenario(scenarioId, scenario, users, tps, dur);
            resp = Json.write(Map.of("scenarioId", scenarioId, "split", split));
        } catch (Exception e) {
            resp = "{\"error\":\"" + e.getMessage().replace("\"", "'") + "\"}";
        }
        return resp;
    }

    /** 统一 JSON 回写:Content-Length 明确;keepAlive 按请求回显。 */
    private static void respond(ChannelHandlerContext ctx, boolean keepAlive,
                                HttpResponseStatus status, String body) {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        FullHttpResponse res = new DefaultFullHttpResponse(
                HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(b));
        res.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/json; charset=utf-8");
        res.headers().setInt(HttpHeaderNames.CONTENT_LENGTH, b.length);
        if (keepAlive) {
            res.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.KEEP_ALIVE);
            ctx.writeAndFlush(res);
        } else {
            res.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
            ctx.writeAndFlush(res).addListener(ChannelFutureListener.CLOSE);
        }
    }

    private String register(Map<String, Object> req) {
        String id = Json.strField(req, "agentId", "");
        int cpus = intField(req, "cpus");
        int maxV = intField(req, "maxVusers");
        Registry.RegisterResult r = registry.register(id, cpus, maxV);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("agentId", r.agentId());
        out.put("accepted", r.accepted());
        if (!r.message().isEmpty()) {
            out.put("message", r.message());
        }
        return Json.write(out);
    }

    private String poll(Map<String, Object> req) {
        String id = Json.strField(req, "agentId", "");
        ShardedTask task;
        synchronized (taskLock) {
            task = pendingTasks.remove(id);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (task != null) {
            out.put("task", task.payloadFor(id));
        }
        return Json.write(out);
    }

    private String heartbeat(Map<String, Object> req) {
        String id = Json.strField(req, "agentId", "");
        int inFlight = intField(req, "inFlight");
        registry.heartbeat(id, inFlight);
        return "{\"ok\":true}";
    }

    private String metrics(Map<String, Object> req) {
        String agentId = Json.strField(req, "agentId", "");
        String scenarioId = Json.strField(req, "scenarioId", "");
        int dropped = intField(req, "dropped");
        int wrapped = intField(req, "ringWrapped");
        List<com.bb_docs.hermitix.load.metrics.Bucket> buckets = new ArrayList<>();
        Object raw = req.get("buckets");
        if (raw instanceof List<?> arr) {
            for (Object o : arr) {
                buckets.add(BucketJsonReader.read(o));
            }
        }
        aggregator.merge(agentId, scenarioId, buckets, dropped, wrapped);
        return "{\"ok\":true}";
    }

    /**
     * 事件入库:task_finished/task_failed 时**清掉代理的任务份额**——
     * 不清的话代理一直显示"在跑",管控台全是幽灵负载(机器早空了)。
     * 事件存最近 200 条(环形):管控台展示与诊断用。
     */
    private String events(Map<String, Object> req) {
        String agentId = Json.strField(req, "agentId", "");
        String kind = Json.strField(req, "event", "");
        String message = Json.strField(req, "message", "");
        registry.heartbeat(agentId, registry.view().stream()
                .filter(v -> v.get("id").equals(agentId))
                .map(v -> ((Number) v.get("inFlight")).intValue())
                .findFirst().orElse(0));
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("agentId", agentId);
        ev.put("event", kind);
        ev.put("message", message);
        ev.put("at", System.currentTimeMillis());
        events.addLast(ev);
        while (events.size() > MAX_EVENTS) {
            events.pollFirst();
        }
        if (com.bb_docs.hermitix.load.agent.ControlPlane.ACTION_STOP.equals(kind)
                || "task_finished".equals(kind) || "task_failed".equals(kind)
                || "stop".equals(kind)) {
            registry.clearTask(agentId);
        }
        LOG.info("[事件] agent={} kind={}{}", agentId, kind,
                message.isEmpty() ? "" : " " + message);
        return "{\"ok\":true}";
    }

    /** 事件流只读视图(管控台/诊断)。 */
    public List<Map<String, Object>> recentEvents() {
        return new ArrayList<>(events);
    }

    private static int intField(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof Number n ? n.intValue() : 0;
    }

    /**
     * 代理上报的桶 JSON → 引擎 Bucket。
     *
     * <p>字段名与 Go 的 BucketPayload 对应(ts/iterations/composeMs/
     * netMs/processMs/errors)。三段耗时是 {count,minMs,maxMs,sumMs}。
     */
    private static final class BucketJsonReader {
        static com.bb_docs.hermitix.load.metrics.Bucket read(Object o) {
            com.bb_docs.hermitix.load.metrics.Bucket b = new com.bb_docs.hermitix.load.metrics.Bucket();
            if (!(o instanceof Map<?, ?> m)) {
                return b;
            }
            Object ts = m.get("ts");
            if (ts instanceof Number n) {
                b.ts = n.longValue();
            }
            Object it = m.get("iterations");
            if (it instanceof Number n) {
                b.iterations.set(n.intValue());
            }
            mergeLatency(b.composeMs, m.get("composeMs"));
            mergeLatency(b.netMs, m.get("netMs"));
            mergeLatency(b.processMs, m.get("processMs"));
            if (m.get("errors") instanceof Map<?, ?> errs) {
                for (var e : errs.entrySet()) {
                    int n = e.getValue() instanceof Number num ? num.intValue() : 0;
                    for (int i = 0; i < n; i++) {
                        b.addError(String.valueOf(e.getKey()));
                    }
                }
            }
            if (m.get("tx") instanceof Map<?, ?> txs) {
                for (var e : txs.entrySet()) {
                    if (e.getValue() instanceof Map<?, ?> st) {
                        var lat = st.get("latencyStat");
                        int count = lat instanceof Map<?, ?> lm
                                && lm.get("count") instanceof Number n
                                ? n.intValue() : 0;
                        double sum = lat instanceof Map<?, ?> lm2
                                && lm2.get("sumMs") instanceof Number n2
                                ? n2.doubleValue() : 0;
                        var tx = b.getOrCreateTx(String.valueOf(e.getKey()));
                        // latency 走与三段耗时同一套 kept 补偿合并;
                        // **不能**逐条 tx.add(均值)——add 会顺带把
                        // errors.ok 每样本加一次,与 errors 字段叠加后
                        // 事务次数双倍(实测 286914 = 143457 × 2)。
                        mergeLatency(tx.latencyStat, lat);
                        if (st.get("errors") instanceof Map<?, ?> terrs) {
                            for (var te : terrs.entrySet()) {
                                int n = te.getValue() instanceof Number num
                                        ? num.intValue() : 0;
                                if (n > 0) {
                                    tx.errors.computeIfAbsent(
                                            String.valueOf(te.getKey()),
                                            k -> new java.util.concurrent.atomic.AtomicInteger())
                                       .addAndGet(n);
                                }
                            }
                        }
                    }
                }
            }
            return b;
        }

        /**
         * 把代理上报的聚合值+样本池<b>累加</b>进本桶。
         *
         * <p>两个曾经都错的点:①直接赋值——多个秒桶互相覆盖而不是
         * 累加(最后一批的值盖掉之前所有);②逐条 tx.add(均值)——
         * add 会顺带把 errors.ok 每样本加一次,再叠加 errors 字段
         * 就双倍计数(实测事务次数恰为迭代 2 倍)。正确姿势与
         * LatencyStat.mergeFrom 同一套 kept 补偿:样本先入池
         * (sumMs 计入),聚合的 sumMs 补"全量-保留样本"差值。
         */
        private static void mergeLatency(com.bb_docs.hermitix.load.metrics.LatencyStat s, Object o) {
            if (!(o instanceof Map<?, ?> m)) {
                return;
            }
            int count = m.get("count") instanceof Number n ? n.intValue() : 0;
            if (count <= 0) {
                return;
            }
            double sumMs = m.get("sumMs") instanceof Number n ? n.doubleValue() : 0;
            double minMs = m.get("minMs") instanceof Number n ? n.doubleValue() : 0;
            double maxMs = m.get("maxMs") instanceof Number n ? n.doubleValue() : 0;
            int preCount = s.count;
            double preSum = s.sumMs;
            double kept = 0;
            int keptN = 0;
            if (m.get("samples") instanceof List<?> arr) {
                for (Object v : arr) {
                    if (v instanceof Number n) {
                        s.mergeSample(1, n.doubleValue());
                        kept += n.doubleValue();
                        keptN++;
                    }
                }
            }
            s.count = preCount + (count - keptN);
            s.sumMs = preSum + (sumMs - kept);
            if (preCount == 0 || minMs < s.minMs) {
                s.minMs = minMs;
            }
            if (maxMs > s.maxMs) {
                s.maxMs = maxMs;
            }
        }
    }
}