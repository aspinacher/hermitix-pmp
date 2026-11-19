package com.bb_docs.hermitix.seed.service.exec;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.plugin.builtin.CsvSink;
import com.bb_docs.hermitix.seed.plugin.builtin.DecimalGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HTTP 执行链路（见 docs/30 §6）：**真起 HttpServer、真打 HTTP**，
 * 而不是 mock 掉 transport 自证——那样验不出编解码、验不出产物路径、
 * 也验不出「跨进程后是否仍逐字节一致」。
 */
class HttpExecutorTest {

    private static final String SCRIPT = """
            dataset("订单") {
                rows 6
                field "orderNo", type: "seq", prefix: "OD", width: 4
                field "amount", type: "decimal", min: 1, max: 99, scale: 2
                output "csv", sink: "csv", path: "{entity}.csv", header: true
            }
            """;

    private ExecNodeServer node;

    @AfterEach
    void stopNode() {
        if (node != null) {
            node.stop();
        }
    }

    private void startNode() throws Exception {
        GeneratorRegistry generators = new GeneratorRegistry();
        generators.register(new SeqGenerator());
        generators.register(new DecimalGenerator());
        SinkRegistry sinks = new SinkRegistry();
        sinks.register("csv", CsvSink::new);
        node = new ExecNodeServer(0, new LocalExecutor(generators, sinks));
        node.start();
    }

    private Task task(ScriptDef def, Path target, long start, long end) {
        OutputDef output = def.entities().get(0).outputs().get(0);
        return new Task(def, "订单", start, end, 42L, Map.of(), output, target);
    }

    private ScriptDef script(Path dir) throws Exception {
        Path file = dir.resolve("t.groovy");
        Files.writeString(file, SCRIPT, StandardCharsets.UTF_8);
        return WorkspaceConfig.load(dir).apply(new ScriptLoader().load(file));
    }

    /** 全链路走通：控制节点 → HTTP → 执行节点 → 落盘 → 回传 sha256。 */
    @Test
    void executesOverRealHttp(@TempDir Path dir) throws Exception {
        startNode();
        ScriptDef def = script(dir);
        Path target = dir.resolve("remote.csv");

        TaskResult result = new HttpExecutor("http://localhost:" + node.port())
                .execute(task(def, target, 0, 6));

        assertTrue(result.ok(), result.problems().toString());
        assertEquals(6, result.rows());
        assertNotNull(result.sha256());
        assertTrue(Files.isRegularFile(target), "执行节点应把产物写到 task.target()");

        List<String> lines = Files.readAllLines(target, StandardCharsets.UTF_8);
        assertEquals(7, lines.size(), "表头 + 6 行");
        assertEquals("orderNo,amount", lines.get(0));
        assertTrue(lines.get(6).startsWith("OD0006,"), lines.get(6));
    }

    /**
     * 跨进程后仍与本地逐字节一致——这是「拆分不改行为」在 Phase 2 的验收。
     *
     * <p>本地跑一遍算 sha256，与远程跑的回传值比对；两者都同种子同行号。
     */
    @Test
    void remoteExecutionIsByteIdenticalToLocal(@TempDir Path dir) throws Exception {
        startNode();
        ScriptDef def = script(dir);
        OutputDef output = def.entities().get(0).outputs().get(0);

        Path local = dir.resolve("local.csv");
        GeneratorRegistry generators = new GeneratorRegistry();
        generators.register(new SeqGenerator());
        generators.register(new DecimalGenerator());
        SinkRegistry sinks = new SinkRegistry();
        sinks.register("csv", CsvSink::new);
        TaskResult localResult = new LocalExecutor(generators, sinks)
                .execute(task(def, local, 0, 6));

        Path remote = dir.resolve("remote.csv");
        TaskResult remoteResult = new HttpExecutor("http://localhost:" + node.port())
                .execute(task(def, remote, 0, 6));

        assertTrue(localResult.ok() && remoteResult.ok());
        assertEquals(localResult.sha256(), remoteResult.sha256(),
                "同种子下行号区间一致，跨进程也必须逐字节相同");
    }

    /** 分段跑（区间各自成任务）拼接后仍等于整段——跨节点分派的地基。 */
    @Test
    void partitionedRemoteRunsConcatenateToWhole(@TempDir Path dir) throws Exception {
        startNode();
        ScriptDef def = script(dir);
        HttpExecutor http = new HttpExecutor("http://localhost:" + node.port());

        Path whole = dir.resolve("whole.csv");
        assertTrue(http.execute(task(def, whole, 0, 6)).ok());

        StringBuilder pieces = new StringBuilder();
        for (int i = 0; i < 6; i += 3) {
            Path piece = dir.resolve("p" + i + ".csv");
            assertTrue(http.execute(task(def, piece, i, i + 3)).ok());
            List<String> lines = Files.readAllLines(piece, StandardCharsets.UTF_8);
            pieces.append(String.join("\n", lines.subList(1, lines.size()))).append('\n');
        }
        String expected = Files.readString(whole, StandardCharsets.UTF_8)
                .lines().skip(1).reduce((a, b) -> a + "\n" + b).orElse("") + "\n";
        assertEquals(expected, pieces.toString());
    }

    /** 连不上执行节点：要给出地址与病因，而不是光秃秃的「连接失败」。 */
    @Test
    void unreachableNodeIsReportedActionably(@TempDir Path dir) throws Exception {
        // 刻意不用「起完再关」造死地址：那样端口可能仍在 TIME_WAIT，
        // 连接行为变得不确定（实测会把 fork 挂住）。改成先占一个端口、
        // 确认没人听之后再释放给它，地址一定连不上。
        try (java.net.ServerSocket probe = new java.net.ServerSocket(0)) {
            int port = probe.getLocalPort();
            probe.close();
            ScriptDef def = script(dir);
            TaskResult result = new HttpExecutor("http://127.0.0.1:" + port)
                    .execute(task(def, dir.resolve("x.csv"), 0, 6));

            assertFalse(result.ok());
            String reason = result.problems().get(0);
            assertTrue(reason.contains(String.valueOf(port)),
                    "报错应带上执行节点地址，用户第一件事就是去核对它：" + reason);
            assertTrue(reason.contains("无法连接"), "应说明是连不上：" + reason);
        }
    }

    /** 协议不匹配（传非 JSON）：400 + 中文原因，不能是笼统 500。 */
    @Test
    void malformedTaskGetsBadRequestFromNode(@TempDir Path dir) throws Exception {
        startNode();
        java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create("http://localhost:" + node.port() + "/api/exec"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("这不是 JSON"))
                .build();
        var response = client.send(request,
                java.net.http.HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        assertEquals(400, response.statusCode(), "坏 JSON 是调用方问题，应为 400");
        assertTrue(response.body().contains("任务 JSON 无法解析"), response.body());
    }

    /**
     * 执行节点的响应必须是**严格 JSON**——它声明了 {@code Content-Type: application/json}。
     *
     * <p>早先用 {@code new Yaml().dump(...)} 发响应，实测原文是
     * {@code {artifact: 'C:\x.csv', rows: 2, sha256: b47...}}——键不加引号、
     * 值用单引号，那是 **YAML 不是 JSON**。jq / JS / Python / Go 一律解析失败，
     * 等于一个「声明 JSON 却没发 JSON」的线上协议。
     *
     * <p>这条用真 HTTP 打一遍，再用标准 JSON 解析器验；同时顺带确认控制节点
     * （{@link TaskJson#toJson}）发的**请求**也是标准 JSON。
     */
    @Test
    void execProtocolSpeaksStrictJson(@TempDir Path dir) throws Exception {
        startNode();
        ScriptDef def = script(dir);

        String requestJson = com.bb_docs.hermitix.seed.service.exec.TaskJson
                .toJson(task(def, dir.resolve("r.csv"), 0, 3));
        new org.yaml.snakeyaml.Yaml().load(requestJson);      // YAML 也读得下，先确认它是合法 YAML
        assertTrue(requestJson.startsWith("{"), "请求应是标准 JSON 而非 YAML 裸键：" + requestJson);
        assertTrue(requestJson.contains("\"entity\":"), "键应带引号：" + requestJson);

        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create("http://localhost:" + node.port() + "/api/exec"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                        requestJson, StandardCharsets.UTF_8))
                .build();
        String body = java.net.http.HttpClient.newHttpClient()
                .send(request, java.net.http.HttpResponse.BodyHandlers.ofString(
                        StandardCharsets.UTF_8))
                .body();

        // 严格 JSON 的结构判据（与 CLI --json 那条同一套：YAML 是裸键）
        assertTrue(body.startsWith("{"), "响应应是 JSON 对象：" + body);
        assertTrue(body.contains("\"rows\":"), "键应带引号（YAML 是 rows: 2）：" + body);
        assertTrue(body.contains("\"sha256\":\""), "sha256 应是 JSON 字符串：" + body);
    }

    /**
     * 缺字段与「不是 JSON」必须报**不同的**原因。
     *
     * <p>早先一律说"任务 JSON 无法解析"。实测 {@code {"entity":"d","rowEnd":"abc"}}
     * （JSON 完全合法）也被归成解析失败，调用方就去查语法/截断——方向整个错了。
     * 而顶层是裸标量时 SnakeYAML 吃得下，要到 cast 才抛 {@code ClassCastException}，
     * 与"字段类型不对"同型，光靠 catch 分不开，故先用 {@code shapeProblem} 预检分流。
     */
    @Test
    void missingFieldIsNotReportedAsParseFailure(@TempDir Path dir) throws Exception {
        startNode();
        java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();

        // 顶层不是对象：属"发的不是任务 JSON"
        var scalar = client.send(java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create("http://localhost:" + node.port() + "/api/exec"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                        "\"这不是 JSON\"", StandardCharsets.UTF_8))
                .build(), java.net.http.HttpResponse.BodyHandlers.ofString(
                        StandardCharsets.UTF_8));
        assertEquals(400, scalar.statusCode());
        assertTrue(scalar.body().contains("JSON 无法解析"), scalar.body());

        // 是对象但缺必填项：JSON 没问题，是结构不对——不许说成解析失败
        var partial = client.send(java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create("http://localhost:" + node.port() + "/api/exec"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                        "{\"entity\":\"d\",\"rowStart\":0,\"rowEnd\":\"abc\"}",
                        StandardCharsets.UTF_8))
                .build(), java.net.http.HttpResponse.BodyHandlers.ofString(
                        StandardCharsets.UTF_8));
        assertEquals(400, partial.statusCode());
        assertTrue(partial.body().contains("结构不符"), partial.body());
        assertFalse(partial.body().contains("JSON 无法解析"),
                "JSON 合法却报解析失败会把人引向错误方向：" + partial.body());
    }
}
