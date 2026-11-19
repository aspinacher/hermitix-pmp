package com.bb_docs.hermitix.load.agent;

import com.bb_docs.hermitix.load.json.Json;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 场景级 parity：同一请求分别走内置 HTTP 与 web-http 插件（场景端到端）。
 *
 * <p>两个临时场景（groovy 脚本，users=2 / iterations=8）经 Runner.run 全链跑完，
 * 各自落一份 json 终局报告——iterations、errors 六分类、netMs 采样数必须一致；
 * 内嵌服务端的命中数也必须一致（请求真的都发出去了）。
 * 插件场景的 driver=web-http 由 bin/plugins/ 的真实构建产物承载（PluginRegistry 扫描）。
 */
class ScenarioParityTest {

    private static HttpServer server;
    private static String base;
    private static final AtomicInteger hits = new AtomicInteger();

    @BeforeAll
    static void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hit", ex -> {
            hits.incrementAndGet();
            byte[] b = "pong".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void tearDown() {
        server.stop(0);
    }

    @Test
    void builtinAndPluginScenariosProduceSameNumbers(@TempDir Path dir) throws Exception {
        writeScript(dir, "Builtin.groovy", "GenA", "api.http('hit', HttpRequest.of('GET', '" + base + "/hit'))");
        writeScript(dir, "Plugin.groovy", "GenB", "api.send('hit', [method:'GET', url:'" + base + "/hit'])");
        Path scenBuiltin = writeScenario(dir, "builtin.yaml", "Builtin.groovy", null, "out-builtin");
        Path scenPlugin = writeScenario(dir, "plugin.yaml", "Plugin.groovy", "web-http", "out-plugin");

        assertEquals(0, Runner.run(scenBuiltin), "内置场景应全绿");
        assertEquals(0, Runner.run(scenPlugin), "插件场景应全绿");

        Map<String, Object> a = totalOf(dir.resolve("out-builtin"));
        Map<String, Object> b = totalOf(dir.resolve("out-plugin"));

        assertEquals(a.get("iterations"), b.get("iterations"), "迭代数一致");
        assertEquals(a.get("errors"), b.get("errors"), "错误六分类一致");
        // netMs 采样数一致,且采样值非 0——插件路径曾恒 0(DriverJson.parse 固定 ZERO)。
        assertEquals(netMsCount(a), netMsCount(b), "netMs 采样数一致");
        assertEquals(netMsCount(a), ((Number) a.get("iterations")).intValue(), "每个迭代一条 netMs 样本");
        assertTrue(netMsMax(a) > 0, "内置路径 netMs 采样值非 0");
        assertTrue(netMsMax(b) > 0, "插件路径 netMs 采样值非 0(曾恒 0)");
        assertTrue(((Number) a.get("iterations")).intValue() > 0, "真的跑了迭代");
        assertEquals(((Number) a.get("iterations")).intValue()
                + ((Number) b.get("iterations")).intValue(), hits.get(),
                "服务端命中数 = 两条路迭代数之和");
    }

    private static void writeScript(Path dir, String name, String className, String actionBody) throws Exception {
        String nl = System.lineSeparator();
        String src = "import com.bb_docs.hermitix.load.api.Api" + nl
                + "import com.bb_docs.hermitix.load.api.Context" + nl
                + "import com.bb_docs.hermitix.load.api.HttpRequest" + nl
                + "import com.bb_docs.hermitix.load.api.Script" + nl
                + nl
                + "class " + className + " implements com.bb_docs.hermitix.load.api.Script {" + nl
                + "    @Override" + nl
                + "    void init(Context ctx, Api api) {}" + nl
                + "    @Override" + nl
                + "    void action(Context ctx, Api api, int iteration) {" + nl
                + "        " + actionBody + nl
                + "    }" + nl
                + "    @Override" + nl
                + "    void end(Context ctx, Api api) {}" + nl
                + "}" + nl
                + nl
                + "new " + className + "()" + nl;
        // 两个脚本类名不同:Groovy 同名类在不同加载器也容易搅浑排查视线,干脆错开。
        Files.writeString(dir.resolve(name), src, StandardCharsets.UTF_8);
    }

    private static Path writeScenario(Path dir, String name, String scriptPath,
                                      String driver, String outDir) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("name: parity-").append(name).append("\n");
        sb.append("script:\n");
        sb.append("  type: groovy\n");
        sb.append("  path: ").append(scriptPath).append("\n");
        if (driver != null) {
            sb.append("  protocol:\n");
            sb.append("    driver: ").append(driver).append("\n");
        }
        sb.append("pool:\n  users: 2\n  workers:\n    compose: 2\n    send: 2\n");
        sb.append("throttle:\n  mode: closed\n");
        sb.append("rampup:\n  mode: all\n");
        sb.append("run:\n  mode: iterations\n  iterations: 8\n");
        sb.append("sinks:\n  - {type: json, dir: ")
                .append(dir.resolve(outDir).toAbsolutePath().toString().replace('\\', '/')).append("}\n");
        Path p = dir.resolve(name);
        Files.writeString(p, sb.toString(), StandardCharsets.UTF_8);
        return p;
    }

    /** netMs 采样数（total.netMs.count）。 */
    @SuppressWarnings("unchecked")
    private static int netMsCount(Map<String, Object> total) {
        Map<String, Object> net = (Map<String, Object>) total.get("netMs");
        return ((Number) net.get("count")).intValue();
    }

    /** netMs 最大采样值（total.netMs.maxMs）；samples 池非空时以池里最大值为准。 */
    @SuppressWarnings("unchecked")
    private static double netMsMax(Map<String, Object> total) {
        Map<String, Object> net = (Map<String, Object>) total.get("netMs");
        double max = ((Number) net.get("maxMs")).doubleValue();
        List<Object> samples = (List<Object>) net.get("samples");
        for (Object s : samples) {
            max = Math.max(max, ((Number) s).doubleValue());
        }
        return max;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> totalOf(Path outDir) throws Exception {
        List<Path> jsons;
        try (Stream<Path> walk = Files.walk(outDir)) {
            jsons = walk.filter(p -> p.toString().endsWith(".json")).toList();
        }
        assertEquals(1, jsons.size(), "每轮恰好一份终局报告(SinkHub 会加场景名/时间戳子目录)");
        Map<String, Object> root = (Map<String, Object>) Json.parse(
                Files.readString(jsons.get(0), StandardCharsets.UTF_8));
        return (Map<String, Object>) root.get("total");
    }
}