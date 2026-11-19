package com.bb_docs.hermitix.seed.web;

import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.GeneratorCatalog;
import com.bb_docs.hermitix.seed.service.InferService;
import com.bb_docs.hermitix.seed.service.ParamService;
import com.bb_docs.hermitix.seed.service.PluginLoader;
import com.bb_docs.hermitix.seed.service.ProjectRegistry;
import com.bb_docs.hermitix.seed.service.PluginPolicy;
import com.bb_docs.hermitix.seed.service.PreviewService;
import com.bb_docs.hermitix.seed.service.Registries;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunResult;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.ServerChannel;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.QueryStringDecoder;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.concurrent.DefaultThreadFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Web 最小可用（见 docs/18）：Netty {@link HttpServerCodec} + 轻量路由暴露 REST，复用应用服务层。
 * （统一规范 §1#5 服务端一律 Netty；2026-11-18 P2 自 JDK 内置 HttpServer 迁移，路由与契约不变。）
 *
 * <p>端点：{@code GET /api/health}、{@code GET /api/scripts[?name=|?dir=]}、
 * {@code POST /api/preview?script=&entity=&rows=&seed=}、{@code POST /api/runs?script=&seed=}、
 * {@code GET /api/artifacts?dir=&file=}、{@code GET|POST /api/plugins}、
 * {@code GET|POST /api/params?script=&entity=&field=[&key=&value=]}、{@code GET /api/generators}、
 * {@code POST /api/infer?name=<文件名>[&type=]}（请求体 = 样例文件原始字节）。
 * 未登记的 {@code /api/} 路径返回 **404 + JSON**（不落进前端页面）。
 *
 * <p>路由语义与 JDK HttpServer 的「最长前缀按路径段匹配」一致：注册了具体前缀的先命中，
 * {@code /api} 兜 404、{@code /} 兜前端页面；{@code /api/previewx} 这类既不等于也不以
 * {@code /api/preview/} 开头的路径不会误进具体端点。
 *
 * <p>所有文件访问都限制在工作区内（防目录穿越）；脚本仍在服务端受限环境执行。
 * 业务处理投给**虚拟线程**（统一规范 §3/§4：EventLoop 不被 Groovy 编译等耗时任务阻塞）。
 */
public final class WebServer {

    /** 聚合后的最大请求体（/api/infer 上传样例用；超过由 aggregator 回 413）。 */
    private static final int MAX_BODY_BYTES = 64 * 1024 * 1024;
    /** 保活连接的读空闲上限：超过即回收（统一规范 §4 空闲管理）。 */
    private static final int IDLE_SECONDS = 300;

    private final Path workspace;
    /** 数据目录（三层模型的注册表所在处）；旧工作区形态下等于 workspace。 */
    private final Path dataDir;
    private final PluginPolicy policy;
    private final Charset dictEncoding;

    /** 路由表：按前缀长度降序，最长前缀优先（与 JDK HttpServer 的匹配语义一致）。 */
    private final List<Route> routes;
    /** 业务执行器：每请求一个虚拟线程（JDK25 定稿特性，统一规范 §3）。 */
    private ExecutorService business;
    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;
    private ServerChannel serverChannel;

    /** 可热重载：重扫插件后整体替换（换进来的注册表对后续运行生效）。 */
    private volatile Registries registries;
    private volatile PluginLoader.Report lastPluginReport;

    public WebServer(Path workspace, int port) throws IOException {
        Path dataDir = workspace.toAbsolutePath().normalize();
        // 三层模型（docs/33）：数据目录若有 systems.yaml，实际工作区是「当前项目 ×
        // 当前迭代」的迭代目录；旧工作区零迁移（resolve 返回原目录本身）。
        this.workspace = ProjectRegistry.at(dataDir).resolve();
        this.dataDir = dataDir;
        WorkspaceConfig config = WorkspaceConfig.load(this.workspace);
        this.policy = config.pluginPolicy();
        this.dictEncoding = config.defaultEncoding();
        this.routes = buildRoutes();
        this.business = Executors.newVirtualThreadPerTaskExecutor();

        this.bossGroup = new NioEventLoopGroup(1, new DefaultThreadFactory("seed-web-boss"));
        this.workerGroup = new NioEventLoopGroup(Math.max(2, Runtime.getRuntime().availableProcessors() / 2),
                new DefaultThreadFactory("seed-web-worker"));
        ServerBootstrap bootstrap = new ServerBootstrap()
                .group(bossGroup, workerGroup)
                .channel(NioServerSocketChannel.class)
                .childOption(ChannelOption.TCP_NODELAY, true)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline()
                                .addLast(new IdleStateHandler(IDLE_SECONDS, 0, 0))
                                .addLast(new HttpServerCodec())
                                .addLast(new HttpObjectAggregator(MAX_BODY_BYTES))
                                .addLast(new WebHandler());
                    }
                });
        ChannelFuture bound = bootstrap.bind(new InetSocketAddress(port)).awaitUninterruptibly();
        if (!bound.isSuccess()) {
            // 绑定失败（如端口被占用）：先关掉刚建的两个线程组再抛——否则它们不随异常关闭，
            // 进程里留下泄漏线程（同 hermitix-mock MetricsHttpServer 的教训）。
            shutdownBusiness();
            closeGroups();
            Throwable cause = bound.cause();
            throw (cause instanceof IOException io) ? io
                    : new IOException("Web 端口绑定失败：" + port, cause);
        }
        this.serverChannel = (ServerChannel) bound.channel();
        reloadPlugins();   // 启动时加载一次
    }

    /** 注册路由：具体端点 → {@code /api} 404 兜底 → {@code /} 前端页面兜底。 */
    private List<Route> buildRoutes() {
        List<Route> list = new ArrayList<>();
        list.add(new Route("/api/health", this::health));
        list.add(new Route("/api/scripts", this::scripts));
        list.add(new Route("/api/preview", this::preview));
        list.add(new Route("/api/runs", this::runs));
        list.add(new Route("/api/artifacts", this::artifacts));
        list.add(new Route("/api/plugins", this::plugins));
        list.add(new Route("/api/params", this::params));
        list.add(new Route("/api/generators", this::generatorsHandler));
        list.add(new Route("/api/infer", this::infer));
        list.add(new Route("/api/projects", this::projects));
        list.add(new Route("/api/iterations", this::iterations));
        // 兜底：**未登记的 /api/ 路径**。少了它，/api/typoooo 会落进 / 这个前端兜底，
        // 返回 **200 + text/html 的页面**——API 调用方拿到的是 HTML，前端按 JSON 解析直接炸，
        // 且看不出是"路径写错了"。
        list.add(new Route("/api", this::unknownApiPath));
        list.add(new Route("/", this::staticResource));   // 前端页面（更长的 /api 前缀优先匹配）
        list.sort(Comparator.comparingInt((Route r) -> r.prefix().length()).reversed());
        return List.copyOf(list);
    }

    public void start() {
        // Netty 在构造里 bind 后即开始服务；保留 start() 以维持既有调用形态
        //（与 JDK HttpServer 时代一致的 start/stop 生命周期）。
    }

    /**
     * **确定性停机**（Netty 4.2 + JDK25 下异步 close 的时序侥幸不再成立，见
     * hermitix-mock docs/开发手册/adr/D6）：先同步关监听套接字——端口立即释放，
     * 快速重绑不撞 {@code Address already in use}；再等在途请求写完响应，最后同步排空线程组。
     */
    public void stop() {
        if (serverChannel != null) {
            serverChannel.close().syncUninterruptibly();
            serverChannel.closeFuture().syncUninterruptibly();
            serverChannel = null;
        }
        shutdownBusiness();
        closeGroups();
    }

    private void shutdownBusiness() {
        if (business != null) {
            business.shutdown();
            try {
                if (!business.awaitTermination(5, TimeUnit.SECONDS)) {
                    business.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                business.shutdownNow();
            }
            business = null;
        }
    }

    private void closeGroups() {
        if (bossGroup != null) {
            bossGroup.shutdownGracefully(0, 5, TimeUnit.SECONDS).syncUninterruptibly();
            bossGroup = null;
        }
        if (workerGroup != null) {
            workerGroup.shutdownGracefully(0, 5, TimeUnit.SECONDS).syncUninterruptibly();
            workerGroup = null;
        }
    }

    public int port() {
        return ((InetSocketAddress) serverChannel.localAddress()).getPort();
    }

    public Path workspace() {
        return workspace;
    }

    // ---- 路由与 HTTP 层 ----

    /** 路由表项：前缀（按路径段匹配，最长前缀优先）→ 处理器。 */
    private record Route(String prefix, Api handler) {
    }

    /** 一次 HTTP 请求的轻量封装（方法 / 解码后路径 / 查询参数 / 请求体）。 */
    record WebExchange(String method, String path, Map<String, String> query, byte[] body) {
    }

    @FunctionalInterface
    private interface Api {
        Object handle(WebExchange exchange) throws Exception;
    }

    /** 带显式 Content-Type 的响应体（静态资源用；其余走 JSON/octet-stream 口径）。 */
    record TypedBody(String contentType, byte[] bytes) {
    }

    /** 前缀之后取最长匹配的那条路由；{@code /} 兜底必然命中。 */
    private Api route(String path) {
        for (Route route : routes) {
            String prefix = route.prefix();
            if (path.equals(prefix) || path.startsWith(prefix.endsWith("/") ? prefix : prefix + "/")) {
                return route.handler();
            }
        }
        return routes.get(routes.size() - 1).handler();
    }

    /** Netty 入口：编解码后的完整请求。 */
    private final class WebHandler extends SimpleChannelInboundHandler<FullHttpRequest> {

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) {
            req.retain();   // 业务挪到虚拟线程执行；SimpleChannelInboundHandler 返回后会自动 release
            try {
                business.execute(() -> dispatch(ctx, req));
            } catch (RuntimeException e) {
                // 执行器已关闭（停机竞态）：释放请求并断开，不留悬挂连接
                req.release();
                ctx.close();
            }
        }

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
            if (evt instanceof IdleStateEvent event && event.state() == IdleState.READER_IDLE) {
                ctx.close();   // 长时间无读的保活连接回收
            } else {
                super.userEventTriggered(ctx, evt);
            }
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            System.err.println("Web 连接异常：" + cause);
            ctx.close();
        }
    }

    /** 业务派发：解析请求 → 查路由 → 统一异常映射（与 JDK HttpServer 时代的 safe() 同口径）。 */
    private void dispatch(ChannelHandlerContext ctx, FullHttpRequest req) {
        try {
            QueryStringDecoder decoder = new QueryStringDecoder(req.uri());
            WebExchange exchange = new WebExchange(req.method().name(), decoder.path(),
                    parseRawQuery(req.uri()), readBody(req.content()));
            try {
                Object result = route(exchange.path()).handle(exchange);
                respond(ctx, req, 200, result);
            } catch (UnknownApiPath e) {
                respond(ctx, req, 404, Map.of("error", String.valueOf(e.getMessage())));
            } catch (IllegalArgumentException e) {
                respond(ctx, req, 400, Map.of("error", String.valueOf(e.getMessage())));
            } catch (Exception e) {
                respond(ctx, req, 500, Map.of("error", String.valueOf(e.getMessage())));
            }
        } catch (Throwable t) {
            // 响应写出失败（对端已断开等）：无从补救，断开连接
            System.err.println("Web 响应写出失败：" + t);
            ctx.close();
        } finally {
            req.release();
        }
    }

    private static byte[] readBody(ByteBuf content) {
        byte[] bytes = new byte[content.readableBytes()];
        content.getBytes(content.readerIndex(), bytes);
        return bytes;
    }

    private void respond(ChannelHandlerContext ctx, FullHttpRequest req, int status, Object body) {
        byte[] bytes;
        String contentType;
        if (body instanceof TypedBody typed) {
            bytes = typed.bytes() == null ? new byte[0] : typed.bytes();
            contentType = typed.contentType();
        } else if (body instanceof byte[] raw) {
            bytes = raw;
            contentType = "application/octet-stream";
        } else {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = body instanceof Map ? (Map<String, Object>) body
                    : Map.of("data", body);
            bytes = Json.of(map).getBytes(StandardCharsets.UTF_8);
            contentType = "application/json; charset=UTF-8";
        }
        boolean head = HttpMethod.HEAD.equals(req.method());
        FullHttpResponse resp = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1,
                HttpResponseStatus.valueOf(status), head ? Unpooled.EMPTY_BUFFER : Unpooled.wrappedBuffer(bytes));
        resp.headers().set(HttpHeaderNames.CONTENT_TYPE, contentType);
        resp.headers().set(HttpHeaderNames.CONTENT_LENGTH, bytes.length);
        if (HttpUtil.isKeepAlive(req)) {
            resp.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.KEEP_ALIVE);
            ctx.writeAndFlush(resp);
        } else {
            ctx.writeAndFlush(resp).addListener(ChannelFutureListener.CLOSE);
        }
    }

    // ---- 端点 ----

    /**
     * 项目与迭代的**注册表 API**（docs/33）：
     *
     * <ul>
     *   <li>{@code GET /api/projects} —— 清单 + 当前；</li>
     *   <li>{@code POST /api/projects?name=} —— 创建并切入；</li>
     *   <li>{@code POST /api/projects/current?name=} —— 切换当前项目；</li>
     *   <li>{@code GET /api/iterations[?project=]} —— 某项目的迭代清单 + 当前；</li>
     *   <li>{@code POST /api/iterations?project=&name=} —— 创建迭代；</li>
     *   <li>{@code POST /api/iterations/current?project=&name=} —— 切换当前迭代。</li>
     * </ul>
     *
     * <p>**切换不会重开服务**：注册表指针落盘后，本服务把 workspace 缓存为字段，
     * 所以切换只影响「下一次启动」——想立即生效请重启 serve。
     * 这是刻意的取舍：热切换 workspace 等于让运行中的请求半途改根目录，
     * 更难调试；而 hermitix-seed serve 本就是个长驻进程，重启成本低（DKT-02）。
     */
    private Object projects(WebExchange exchange) throws IOException {
        Map<String, String> query = exchange.query();
        ProjectRegistry registry = ProjectRegistry.at(dataDir);
        String action = subPath(exchange.path(), "/api/projects");
        Map<String, Object> body = new LinkedHashMap<>();
        if ("current".equals(action) && exchange.method().equalsIgnoreCase("POST")) {
            registry.setCurrentProject(require(query, "name"));
            body.put("switched", require(query, "name"));
        } else if (!action.isBlank()) {
            throw new IllegalArgumentException("未知的项目动作：" + action
                    + "（可用 /api/projects 与 /api/projects/current）");
        } else if (exchange.method().equalsIgnoreCase("POST")) {
            String name = require(query, "name");
            registry.createProject(name);
            body.put("created", name);
        }
        body.put("multi", registry.isMultiProject());
        body.put("projects", registry.projects());
        body.put("current", registry.currentProject());
        return body;
    }

    private Object iterations(WebExchange exchange) throws IOException {
        Map<String, String> query = exchange.query();
        ProjectRegistry registry = ProjectRegistry.at(dataDir);
        String action = subPath(exchange.path(), "/api/iterations");
        String project = query.getOrDefault("project", registry.currentProject());
        Map<String, Object> body = new LinkedHashMap<>();
        if ("current".equals(action) && exchange.method().equalsIgnoreCase("POST")) {
            registry.setCurrentIteration(project, require(query, "name"));
            body.put("switched", require(query, "name"));
        } else if (!action.isBlank()) {
            throw new IllegalArgumentException("未知的迭代动作：" + action
                    + "（可用 /api/iterations 与 /api/iterations/current）");
        } else if (exchange.method().equalsIgnoreCase("POST")) {
            String name = require(query, "name");
            registry.createIteration(project, name);
            body.put("created", name);
        }
        body.put("project", project);
        body.put("multi", registry.isMultiProject());
        body.put("iterations", registry.iterations(project));
        body.put("current", registry.currentIteration(project));
        body.put("workspace", workspace.toString());
        return body;
    }

    /**
     * 取前缀之后的那段路径：{@code GET /api/projects/current} → {@code current}；
     * 恰好等于前缀 → 空串。用来在一组「集合 + 成员动作」上做二级路径。
     */
    private static String subPath(String path, String prefix) {
        if (path == null) {
            return "";
        }
        String normalized = path.replace("\\", "/");
        if (!normalized.startsWith(prefix)) {
            return "";
        }
        String rest = normalized.substring(prefix.length());
        return rest.startsWith("/") ? rest.substring(1) : rest;
    }

    /**
     * {@code POST /api/infer?name=<文件名>[&type=auto]}：请求体是样例文件的**原始字节**。
     *
     * <p>为什么用原始字节而不是 multipart/form-data：反推只需要字节 + 文件名
     * （文件名决定 auto 判别时走哪条路）。表单解析要多写一层，而这里的调用方是
     * 前端 fetch 与 curl，两者都能直接发字节。
     *
     * <p>样例落盘位置：{@code <工作区>/.hermitix-seed/samples/<文件名>}——**响应里带回路径**，
     * 用户知道自己的上传去哪儿了（工具默默往工作区塞文件，比报错更糟）。
     *
     * <p><b>刻意不支持 {@code db}</b>：那要的是 JDBC 连接串与凭据，等于让浏览器
     * 连任意数据库（docs/18 §10 安全）。DB 反推目前只有 CLI 提供
     * （{@code hermitix-seed infer --type db --url ...}）。
     */
    private Object infer(WebExchange exchange) throws IOException {
        requireMethod(exchange, "POST");
        Map<String, String> query = exchange.query();
        String type = query.getOrDefault("type", "auto");
        if ("db".equalsIgnoreCase(type)) {
            throw new IllegalArgumentException(
                    "Web 端不提供 db 反推（那要数据库连接串与凭据）；请改用 CLI："
                            + "hermitix-seed infer --type db --url 连接串 --table 表名");
        }
        byte[] bytes = exchange.body();
        if (bytes.length == 0) {
            throw new IllegalArgumentException("请求体是空的——请把样例文件内容作为请求体上传");
        }
        String name = query.getOrDefault("name", "sample.txt").trim();
        if (name.contains("/") || name.contains("\\") || name.equals("..")) {
            throw new IllegalArgumentException("文件名不能含路径分隔符：" + name);
        }
        Path sampleDir = workspace.resolve(".hermitix-seed").resolve("samples");
        Files.createDirectories(sampleDir);
        Path sample = sampleDir.resolve(name);
        Files.write(sample, bytes);

        InferService.Result result = InferService.inferFile(sample, type);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("kind", result.kind());
        body.put("sampleType", result.sampleType());
        body.put("sample", workspace.relativize(sample).toString());
        body.put("hasHeader", result.hasHeader());
        if (result.encoding() != null) {
            body.put("encoding", result.encoding());
        }
        if (result.width() != null) {
            body.put("width", result.width());
        }
        if (result.delimiter() != null) {
            body.put("delimiter", result.delimiter());
        }
        if (result.primaryKey() != null) {
            body.put("primaryKey", result.primaryKey());
        }
        List<Map<String, Object>> columns = new ArrayList<>();
        for (InferService.Column column : result.columns()) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("name", column.name());
            c.put("semantic", column.semantic());
            c.put("confidence", column.confidence());
            c.put("generator", column.generator());
            c.put("params", column.params());
            c.put("needsReview", column.needsReview());
            columns.add(c);
        }
        body.put("columns", columns);
        body.put("notes", result.notes());
        body.put("draft", result.draft());
        return body;
    }

    /**
     * 未登记的 {@code /api/} 路径：抛 {@link UnknownApiPath}（由 dispatch 翻成 404）。
     *
     * <p>报错要点名**用户敲的那条路径**与「去哪里看可用清单」——只说 404 Not Found
     * 等于把人推去查网络，而病因就在他自己敲的路径上。
     */
    private Object unknownApiPath(WebExchange exchange) {
        throw new UnknownApiPath(exchange.path());
    }

    /** 接口路径未登记：要的是 404，不是 400/500，故单独一个类型让 dispatch 区分。 */
    private static final class UnknownApiPath extends RuntimeException {
        UnknownApiPath(String path) {
            super("接口路径不存在：" + path + "（可用接口见 `hermitix-seed serve` 启动日志与 docs/18 §6）");
        }
    }

    private Object health(WebExchange exchange) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("workspace", workspace.toString());
        return body;
    }

    private Object scripts(WebExchange exchange) throws IOException {
        Map<String, String> query = exchange.query();
        String name = query.get("name");
        if (name != null) {
            return scriptJson(new ScriptLoader().load(scriptWithin(name)));
        }
        Path dir = query.containsKey("dir") ? within(query.get("dir")) : scriptDir();
        List<String> names = new ArrayList<>();
        // 列出 **scripts/ 与迭代根** 两处的脚本并去重：三层模型的脚本在 scripts/，
        // 旧工作区就在根。只列一处会让另一处的脚本「消失得莫名其妙」——
        // 2026-11-15 实测：建了迭代（骨架带 scripts/）却发现脚本列表为空。
        for (Path base : List.of(dir, workspace)) {
            if (Files.isDirectory(base)) {
                try (var stream = Files.newDirectoryStream(base, "*.groovy")) {
                    for (Path path : stream) {
                        String n = path.getFileName().toString();
                        if (!names.contains(n)) {
                            names.add(n);
                        }
                    }
                }
            }
        }
        names.sort(String::compareTo);
        return Map.of("scripts", names);
    }
    /**
     * 脚本目录：三层模型（docs/33 §2）下是 {@code <迭代>/scripts/}；
     * 旧工作区脚本就在迭代根，故该目录不存在时退回根——**零迁移**。
     */
    private Path scriptDir() {
        Path scripts = workspace.resolve("scripts");
        return Files.isDirectory(scripts) ? scripts : workspace;
    }

    /**
     * 解析脚本名到实际文件：先 {@code scripts/<名>}（三层模型），
     * 后退回 {@code <工作区根>/<名>}（旧工作区）。越界检查不变。
     *
     * <p>找不到时抛 {@link IllegalArgumentException} → 被 dispatch 归成 **400**：
     * 那是用户传错参数，不是服务端崩了；混同会把人引向错误方向。
     */
    private Path scriptWithin(String relative) {
        Path candidate = scriptDir().resolve(relative).normalize();
        if (!Files.isRegularFile(candidate)) {
            candidate = workspace.resolve(relative).normalize();
        }
        if (!candidate.startsWith(workspace)) {
            throw new IllegalArgumentException("路径越出工作区：" + relative);
        }
        if (!Files.isRegularFile(candidate)) {
            throw new IllegalArgumentException("脚本文件不存在：" + relative
                    + "（已找 scripts/ 与工作区根）");
        }
        return candidate;
    }

    private Object preview(WebExchange exchange) throws IOException {
        requireMethod(exchange, "POST");
        Map<String, String> query = exchange.query();
        ScriptDef script = new ScriptLoader().load(scriptWithin(require(query, "script")));
        EntityDef entity = pickEntity(script, query.get("entity"));
        int rows = intOr(query.get("rows"), 20);
        long seed = longOr(query.get("seed"), 1L);
        RunOptions options = new RunOptions(Map.of(), seed, workspace, null, LocalDateTime.now(),
                null, null, dictEncoding);

        PreviewService service = new PreviewService(registries.generators());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("entity", entity.name());
        body.put("totalRows", entity.rows());

        OutputDef output = entity.outputs().stream()
                .filter(o -> "fixed-file".equals(o.sink())).findFirst().orElse(null);
        if (output != null) {
            PreviewService.Preview preview = service.preview(script, entity, output, rows, options);
            body.put("sink", output.sink());
            body.put("width", preview.width());
            body.put("columnStarts", preview.columnStarts());
            body.put("lines", preview.lines());
        } else {
            List<String> lines = new ArrayList<>();
            for (RowData row : service.rows(script, entity, rows, options)) {
                lines.add(describe(row));
            }
            body.put("lines", lines);
        }
        return body;
    }

    private Object runs(WebExchange exchange) throws IOException {
        requireMethod(exchange, "POST");
        Map<String, String> query = exchange.query();
        String scriptPath = require(query, "script");
        ScriptDef script = new ScriptLoader().load(scriptWithin(scriptPath));
        long seed = longOr(query.get("seed"), 1L);

        RunResult result = new RunService(registries.generators(), registries.sinks())
                .run(script, new RunOptions(Map.of(), seed, workspace.resolve("output"), null,
                        LocalDateTime.now(), scriptPath, null, dictEncoding));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("batchDir", workspace.relativize(result.batchDir()).toString().replace('\\', '/'));
        body.put("runId", result.runId());
        body.put("files", result.files().stream()
                .map(f -> result.batchDir().relativize(f).toString().replace('\\', '/')).toList());
        body.put("manifest", workspace.relativize(result.manifest()).toString().replace('\\', '/'));
        return body;
    }

    private Object artifacts(WebExchange exchange) throws IOException {
        Map<String, String> query = exchange.query();
        Path dir = within(require(query, "dir"));
        String file = query.get("file");
        if (file != null) {
            Path target = dir.resolve(file).normalize();
            if (!target.startsWith(dir) || !Files.isRegularFile(target)) {
                throw new IllegalArgumentException("文件不存在：" + file);
            }
            return Files.readAllBytes(target);
        }
        List<Map<String, Object>> files = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (var walk = Files.walk(dir)) {
                for (Path path : walk.filter(Files::isRegularFile).limit(2000).toList()) {
                    files.add(Map.of(
                            "name", dir.relativize(path).toString().replace('\\', '/'),
                            "bytes", Files.size(path)));
                }
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("dir", workspace.relativize(dir).toString().replace('\\', '/'));
        body.put("files", files);
        return body;
    }

    /**
     * 重扫插件目录并**整体替换**注册表（见 docs/06 §6 的热插拔）。
     *
     * <p>正在进行的运行持有旧注册表、不受影响；**后续**运行使用新注册表——因此可以
     * 在服务运行中装卸插件。
     */
    private synchronized PluginLoader.Report reloadPlugins() {
        GeneratorRegistry generators = DefaultPlugins.generators();
        SinkRegistry sinks = DefaultPlugins.sinks();
        PluginLoader.Report report = new PluginLoader()
                .load(Registries.pluginDirs(workspace), generators, sinks, policy);
        this.registries = new Registries(generators, sinks);
        this.lastPluginReport = report;
        for (PluginLoader.Loaded plugin : report.loaded()) {
            System.out.println("已加载插件：" + plugin.name() + " " + plugin.version()
                    + "（注册 " + plugin.registered() + " 项）");
        }
        for (String skipped : report.skipped()) {
            System.err.println("插件已跳过：" + skipped);
        }
        return report;
    }

    /** {@code GET /api/plugins} 列出已加载插件；{@code POST /api/plugins} 重扫（热重载）。 */
    private Object plugins(WebExchange exchange) throws IOException {
        if ("POST".equalsIgnoreCase(exchange.method())) {
            reloadPlugins();
        }
        PluginLoader.Report report = lastPluginReport;
        List<Map<String, Object>> loaded = new ArrayList<>();
        if (report != null) {
            for (PluginLoader.Loaded plugin : report.loaded()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", plugin.id());
                item.put("name", plugin.name());
                item.put("version", plugin.version());
                item.put("api", plugin.api());
                item.put("sha256", plugin.sha256());
                item.put("registered", plugin.registered());
                loaded.add(item);
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("plugins", loaded);
        body.put("skipped", report == null ? List.of() : report.skipped());
        return body;
    }

    /** 前端静态资源：取 classpath 的 {@code web/} 下文件；未知路径回落到首页（单页应用）。 */
    private Object staticResource(WebExchange exchange) throws IOException {
        String path = exchange.path();
        if (path == null || path.isEmpty() || path.equals("/")) {
            path = "/index.html";
        }
        byte[] bytes = readResource("web" + path);
        if (bytes == null) {
            path = "/index.html";
            bytes = readResource("web/index.html");
        }
        return new TypedBody(contentType(path), bytes);
    }

    private static byte[] readResource(String name) throws IOException {
        try (InputStream in = WebServer.class.getClassLoader().getResourceAsStream(name)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    private static String contentType(String path) {
        if (path.endsWith(".html")) {
            return "text/html; charset=UTF-8";
        }
        if (path.endsWith(".css")) {
            return "text/css; charset=UTF-8";
        }
        if (path.endsWith(".js")) {
            return "application/javascript; charset=UTF-8";
        }
        if (path.endsWith(".svg")) {
            return "image/svg+xml";
        }
        return "application/octet-stream";
    }

    /**
     * {@code GET /api/params?script=&entity=&field=} 读字段参数；
     * {@code POST 同上 + &key=&value=} 写回（定向文本替换脚本）。
     */
    private Object params(WebExchange exchange) throws IOException {
        Map<String, String> query = exchange.query();
        Path script = scriptWithin(require(query, "script"));
        String entity = require(query, "entity");
        String field = require(query, "field");

        if ("POST".equalsIgnoreCase(exchange.method())) {
            // 传真注册表：拦住「该生成器不读这个参数」的写入。不拦的话
            // Web 表单会把一个永不生效的参数写进脚本，且 check/run 都不报。
            ParamService.write(script, entity, field,
                    require(query, "key"), ParamService.parseText(require(query, "value")),
                    registries.generators());
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("entity", entity);
        body.put("field", field);
        body.put("params", ParamService.read(script, entity, field));
        return body;
    }

    /**
     * {@code GET /api/generators} 列出全部字段生成器及其**参数自描述**。
     *
     * <p>这是「插件无需改内核即可被 UI 识别并编辑参数」的关键接口（docs/13 §6 的 M6 验收）：
     * 第三方插件只要实现 {@code params()},其参数就会自动出现在这里。
     */
    private Object generatorsHandler(WebExchange exchange) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (String type : registries.generators().types().stream().sorted().toList()) {
            Generator generator = registries.generators().generator(type);
            if (generator == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", type);
            item.put("label", GeneratorCatalog.label(type));
            item.put("description", GeneratorCatalog.description(type));
            List<Map<String, Object>> params = new ArrayList<>();
            for (ParamSpec spec : generator.params()) {
                Map<String, Object> param = new LinkedHashMap<>();
                param.put("key", spec.key());
                param.put("label", spec.label());
                param.put("kind", spec.kind().name());
                param.put("default", spec.defaultValue());
                param.put("options", spec.options());
                params.add(param);
            }
            item.put("params", params);
            items.add(item);
        }
        return Map.of("generators", items);
    }

    // ---- 辅助 ----

    private Map<String, Object> scriptJson(ScriptDef script) {
        List<Map<String, Object>> entities = new ArrayList<>();
        for (EntityDef entity : script.entities()) {
            List<Map<String, Object>> fields = new ArrayList<>();
            for (FieldDef field : entity.fields()) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("name", field.name());
                f.put("type", field.type());
                fields.add(f);
            }
            List<Map<String, Object>> outputs = new ArrayList<>();
            for (OutputDef output : entity.outputs()) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("name", output.name());
                o.put("sink", output.sink());
                o.put("path", output.path());
                outputs.add(o);
            }
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("name", entity.name());
            e.put("rows", entity.rows());
            e.put("fields", fields);
            e.put("outputs", outputs);
            entities.add(e);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", script.name());
        body.put("entities", entities);
        return body;
    }

    private static EntityDef pickEntity(ScriptDef script, String name) {
        if (name != null) {
            return script.entities().stream().filter(e -> e.name().equals(name)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("脚本中不存在实体：" + name));
        }
        return script.entities().get(0);
    }

    private static String describe(RowData row) {
        StringBuilder sb = new StringBuilder();
        for (RowData.NamedValue value : row.values()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(value.name()).append('=').append(value.value().asText());
        }
        return sb.toString();
    }

    /** 把路径限制在工作区内（防目录穿越）。 */
    private Path within(String relative) {
        Path resolved = workspace.resolve(relative).normalize();
        if (!resolved.startsWith(workspace)) {
            throw new IllegalArgumentException("路径越出工作区：" + relative);
        }
        return resolved;
    }

    private static void requireMethod(WebExchange exchange, String method) {
        if (!method.equalsIgnoreCase(exchange.method())) {
            throw new IllegalArgumentException("该端点仅支持 " + method);
        }
    }

    private static String require(Map<String, String> query, String key) {
        String value = query.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缺少参数：" + key);
        }
        return value;
    }

    /**
     * 与 JDK HttpServer 时代同一套解析：按 {@code &} 切、{@link URLDecoder} 解码
     * （{@code +} 视作空格）。双编码穿越（%252e）等边界行为依赖它——
     * **别换成** {@code QueryStringDecoder.parameters()}，行为面要一次只动一处。
     */
    private static Map<String, String> parseRawQuery(String uri) {
        Map<String, String> params = new LinkedHashMap<>();
        int q = uri.indexOf('?');
        if (q < 0) {
            return params;
        }
        String raw = uri.substring(q + 1);
        if (raw.isEmpty()) {
            return params;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            params.put(URLDecoder.decode(key, StandardCharsets.UTF_8),
                    URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return params;
    }

    /** 解析整数查询参数；缺失或空白时用默认值。 */
    private static int intOr(String v, int def) {
        long parsed = parseLong(v, def);
        if (parsed < Integer.MIN_VALUE || parsed > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("查询参数 [" + v.trim() + "] 超出整数范围");
        }
        return (int) parsed;
    }

    private static long longOr(String v, long def) {
        return parseLong(v, def);
    }

    /**
     * 解析失败要报「给了什么、要求是什么」。早先直接抛 {@code NumberFormatException}，
     * 前端只收到 {@code For input string: "abc"}——既不知道是哪个参数，
     * 也不知道该给什么，等于没提示。
     */
    private static long parseLong(String v, long def) {
        if (v == null || v.isBlank()) {
            return def;
        }
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "查询参数必须是整数，当前值 [" + v.trim() + "] 无法解析");
        }
    }
}
