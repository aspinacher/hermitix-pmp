package com.bb_docs.hermitix.seed.service.exec;

import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/**
 * 执行节点（见 docs/30 §6）：一个只做「执行任务」的 HTTP 服务。
 *
 * <p>刻意与 {@code WebServer}（控制节点的 Web 端）分开——两者的职责、暴露面、
 * 可信假设都不同：控制节点面向人与前端，执行节点只面向控制节点，且**不提供**
 * 任何读文件/列目录/写参数的能力，收到什么就跑什么。
 *
 * <p>两个端点：
 * <ul>
 *   <li>{@code POST /api/exec}——body 是 {@link Task} 的 JSON，响应 {@link TaskResult}；</li>
 *   <li>{@code GET /api/artifacts?file=<绝对路径>}——取回本节点写过的产物内容，
 *       供控制节点在**不共享文件系统**时拉取（见 docs/30 §8）。</li>
 * </ul>
 *
 * <p><b>artifacts 端点为什么必须白名单</b>：它读文件，若无限制就是一个远程任意
 * 文件读取口子。所以只允许读本节点**自己写出过**的路径（{@link WrittenLog}），
 * 别的路径一律 404。执行节点通常跑在可信内网，但这层不能省。
 *
 * <p>错误处理沿用 {@code WebServer} 的同一套口径：参数问题 400，其它 500，
 * 且都要给中文可读原因——执行节点跑在另一台机器上，报错看不懂就没法排查。
 */
public final class ExecNodeServer {

    /** 本节点实际写出过的产物：artifacts 端点只认这些路径（见 docs/30 §8）。 */
    private final WrittenLog written = new WrittenLog();

    private final HttpServer server;
    private final LocalExecutor executor;

    public ExecNodeServer(int port) throws IOException {
        this(port, (LocalExecutor) null);
    }

    /**
     * @param executor 调用方自带的执行器（测试用）；传 {@code null} 则用内置默认。
     *                 无论哪种，最终都会把产物登记切到**本 server 这份**
     *                 {@link #written}——否则 artifacts 端点查的是一份没人写的白名单。
     */
    public ExecNodeServer(int port, LocalExecutor executor) throws IOException {
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        LocalExecutor base = executor == null
                ? new LocalExecutor(DefaultPlugins.generators(), DefaultPlugins.sinks())
                : executor;
        this.executor = base.withWrittenLog(written);
        server.createContext("/api/exec", exchange -> {
            try {
                handle(exchange);
            } finally {
                exchange.close();
            }
        });
        server.createContext("/api/artifacts", exchange -> {
            try {
                handleArtifact(exchange);
            } finally {
                exchange.close();
            }
        });
        server.setExecutor(Executors.newFixedThreadPool(4));
    }

    private void handle(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            respond(exchange, 405, "{\"error\":\"只支持 POST\"}");
            return;
        }
        String body;
        try (InputStream in = exchange.getRequestBody()) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            respond(exchange, 400, "{\"error\":\"读取请求体失败：" + e.getMessage() + "\"}");
            return;
        }
        if (body.isBlank()) {
            respond(exchange, 400, "{\"error\":\"请求体为空，应为 Task 的 JSON\"}");
            return;
        }
        final Task task;
        String shape = shapeProblem(body);
        if (shape != null) {
            // 顶层连对象都不是——这属于"发的不是任务 JSON"，与缺字段分开报
            respond(exchange, 400, "{\"error\":\"任务 JSON 无法解析：" + shape + "\"}");
            return;
        }
        try {
            task = TaskJson.fromJson(body);
        } catch (NullPointerException | ClassCastException e) {
            // **缺字段/类型不对**与「JSON 语法错」是两回事，报错必须分开：
            // 早先一律说"任务 JSON 无法解析"，调用方就去查语法/截断，
            // 而实际上 JSON 好得很，是少了 script / entity 这类必填项。
            // 实测：{"entity":"d","rowStart":0,"rowEnd":"abc"} 会被当成解析失败报出来。
            //
            // 为什么不能只靠 catch 的类型区分：传 "这不是 JSON" 时 SnakeYAML 把它
            // 解析成**字符串标量**，后面 cast 成 Map 抛的也是 ClassCastException——
            // 与"字段类型不对"同型。故先用一次结构预检分流（见 {@link #shapeProblem}）。
            respond(exchange, 400, "{\"error\":\"任务结构不符（需要 script/entity/rowStart/"
                    + "rowEnd/seed/params/output/target 且类型正确）：" + text(e) + "\"}");
            return;
        } catch (RuntimeException e) {
            // 解析失败几乎是「协议版本不匹配」或「传输被截断」，
            // 必须点明是任务 JSON 的问题，而不是笼统的 500
            respond(exchange, 400, "{\"error\":\"任务 JSON 无法解析：" + text(e) + "\"}");
            return;
        }
        TaskResult result = executor.execute(task);
        respond(exchange, 200, TaskJson.toJson(result));
    }

    /**
     * {@code GET /api/artifacts?file=<绝对路径>}：取回本节点写过的产物。
     *
     * <p>白名单在 {@link WrittenLog}——只读本节点自己写过的路径。这样做不是为了
     * 「不方便」，而是因为一个能读任意文件的端点就是远程任意文件读取。
     */
    private void handleArtifact(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            respond(exchange, 405, "{\"error\":\"只支持 GET\"}");
            return;
        }
        String raw = exchange.getRequestURI().getRawQuery();
        String file = null;
        if (raw != null) {
            for (String pair : raw.split("&")) {
                int eq = pair.indexOf('=');
                String key = eq < 0 ? pair : pair.substring(0, eq);
                if (key.equals("file")) {
                    file = eq < 0 ? "" : java.net.URLDecoder.decode(
                            pair.substring(eq + 1), StandardCharsets.UTF_8);
                }
            }
        }
        if (file == null || file.isBlank()) {
            respond(exchange, 400, "{\"error\":\"缺少参数：file（应是本节点写过的产物绝对路径）\"}");
            return;
        }
        java.nio.file.Path path = java.nio.file.Path.of(file).toAbsolutePath().normalize();
        if (!written.contains(path)) {
            // 不说「文件不存在」而说「未登记」——那才是不给的真正原因，
            // 也避免借这个端点探测文件系统
            respond(exchange, 404, "{\"error\":\"该路径不是本节点写过的产物，拒绝读取\"}");
            return;
        }
        if (!java.nio.file.Files.isRegularFile(path)) {
            respond(exchange, 410, "{\"error\":\"产物已不在本节点磁盘上：" + file + "\"}");
            return;
        }
        // 流式吐：不把整个产物读进内存。测试数据动辄 GB 级，
        // readAllBytes 会在执行节点上先炸一次堆（见 docs/30 §8 的已知受限）。
        long size = java.nio.file.Files.size(path);
        exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
        exchange.sendResponseHeaders(200, size);
        try (OutputStream out = exchange.getResponseBody();
             InputStream in = java.nio.file.Files.newInputStream(path)) {
            in.transferTo(out);
        }
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    public int port() {
        return server.getAddress().getPort();
    }

    /**
     * 预检：请求体必须是 **JSON 对象**，否则后面 cast 一定抛
     * {@link ClassCastException}——而它与「字段类型不对」同型，光靠 catch 分不开。
     *
     * <p>所以在这里先把"根本不是对象"（裸标量、列表）拦下来，归到
     * 「JSON 无法解析」；剩下的才可能是缺字段/类型错。返回中文原因，没问题返回 null。
     */
    private static String shapeProblem(String body) {
        Object parsed;
        try {
            parsed = new org.yaml.snakeyaml.Yaml().load(body);
        } catch (RuntimeException e) {
            return "不是合法 JSON/YAML";
        }
        if (parsed == null) {
            return "内容为空";
        }
        return parsed instanceof java.util.Map<?, ?> ? null : "顶层不是对象（是 "
                + parsed.getClass().getSimpleName() + "）";
    }

    /** 异常→可读文案：NPE 之类 message 为空的也要说清是什么，别只回类名。 */
    private static String text(Throwable e) {
        if (e.getMessage() == null || e.getMessage().isBlank()) {
            return e.getClass().getSimpleName();
        }
        return e.getMessage();
    }

}
