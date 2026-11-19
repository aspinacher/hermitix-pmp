package com.bb_docs.hermitix.seed.web;

import com.bb_docs.hermitix.seed.spi.Generator;
import com.example.plugin.TestPluginGenerator;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Web 接口层：起真服务、用 HttpClient 打。（浏览器渲染不在覆盖范围。） */
class WebServerTest {

    private static final String SCRIPT = """
            dataset("订单") {
                rows 3
                field "orderNo", type: "seq", prefix: "OD", width: 4
                field "金额",    type: "decimal", min: 1, max: 99, scale: 2
                output "文件", sink: "csv", path: "订单.csv"
            }
            """;

    private final HttpClient client = HttpClient.newHttpClient();
    private WebServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop();
        }
    }

    private void start(Path workspace) throws Exception {
        server = new WebServer(workspace, 0);
        server.start();
    }

    private String url(String path) {
        return "http://localhost:" + server.port() + path;
    }

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url(path))).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** 带请求体的 POST（/api/infer 上传样例用）。 */
    private HttpResponse<String> post(String path, byte[] body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url(path)))
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> post(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url(path)))
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static void writeScript(Path dir, String name) throws Exception {
        Files.writeString(dir.resolve(name), SCRIPT, StandardCharsets.UTF_8);
    }

    /**
     * /api/generators 的自描述要能覆盖高频生成器的关键参数。
     *
     * <p>Web 前端的字段表单完全靠这个端点。
     * 实测 2026-11-10 之前 seq 的 params 是空数组，于是前端画不出任何输入项。
     */
    @Test
    void generatorsEndpointExposesSeqParams(@TempDir Path dir) throws Exception {
        start(dir);
        HttpResponse<String> r = get("/api/generators");
        assertEquals(200, r.statusCode());

        String body = r.body();
        assertTrue(body.contains("\"type\":seq") || body.contains("seq"), body);
        assertTrue(body.contains("prefix"), "seq 的前缀应出现在自描述里：" + body);
        assertTrue(body.contains("width"), "seq 的定宽应出现在自描述里：" + body);
    }

    @Test
    void healthListsScriptsAndShowsDetail(@TempDir Path dir) throws Exception {
        writeScript(dir, "订单造数.groovy");
        start(dir);

        assertTrue(get("/api/health").body().contains("\"status\":\"ok\""));
        assertTrue(get("/api/scripts").body().contains("订单造数.groovy"));

        HttpResponse<String> detail = get("/api/scripts?name=订单造数.groovy");
        assertEquals(200, detail.statusCode(), detail.body());
        assertTrue(detail.body().contains("orderNo"), detail.body());
        assertTrue(detail.body().contains("fixed-file") || detail.body().contains("csv"), detail.body());
    }

    @Test
    void previewReturnsRows(@TempDir Path dir) throws Exception {
        writeScript(dir, "s.groovy");
        start(dir);

        HttpResponse<String> preview = post("/api/preview?script=s.groovy&entity=订单&rows=2");
        assertEquals(200, preview.statusCode(), preview.body());
        assertTrue(preview.body().contains("OD0001"), preview.body());
    }

    @Test
    void runProducesBatchAndArtifactsAreListedAndDownloadable(@TempDir Path dir) throws Exception {
        writeScript(dir, "s.groovy");
        start(dir);

        HttpResponse<String> run = post("/api/runs?script=s.groovy&seed=1");
        assertEquals(200, run.statusCode(), run.body());
        assertTrue(run.body().contains("\"batchDir\""), run.body());

        Path outputDir = dir.resolve("output");
        assertTrue(Files.exists(outputDir), "运行应产出到工作区的 output 目录");
        Path batch = Files.list(outputDir).findFirst().orElseThrow();

        HttpResponse<String> list = get("/api/artifacts?dir=output/" + batch.getFileName());
        assertEquals(200, list.statusCode(), list.body());
        assertTrue(list.body().contains("订单.csv"), list.body());

        HttpResponse<byte[]> file = client.send(
                HttpRequest.newBuilder(URI.create(url(
                        "/api/artifacts?dir=output/" + batch.getFileName() + "&file=订单.csv"))).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, file.statusCode());
        assertTrue(new String(file.body(), StandardCharsets.UTF_8).contains("OD0001"));
    }

    private static Path writePluginJar(Path workspace) throws Exception {
        Path plugins = workspace.resolve(".hermitix-seed/plugins");
        Files.createDirectories(plugins);
        Path jar = plugins.resolve("demo.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry("META-INF/hermitix/plugin.json"));
            zip.write(("{\"id\":\"com.example.demo\",\"name\":\"示例插件\",\"version\":\"1.0.0\","
                    + "\"hermitix-seedApi\":\"1.x\",\"entrypoints\":[\"" + com.example.plugin.TestPluginGenerator.class.getName() + "\"]}")
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            String resource = "/" + com.example.plugin.TestPluginGenerator.class.getName().replace('.', '/') + ".class";
            try (InputStream in = com.example.plugin.TestPluginGenerator.class.getResourceAsStream(resource)) {
                zip.putNextEntry(new ZipEntry(com.example.plugin.TestPluginGenerator.class.getName().replace('.', '/') + ".class"));
                zip.write(in.readAllBytes());
                zip.closeEntry();
            }
        }
        return jar;
    }

    @Test
    void pluginsEndpointListsAndHotReloads(@TempDir Path dir) throws Exception {
        start(dir);

        HttpResponse<String> before = get("/api/plugins");
        assertEquals(200, before.statusCode(), before.body());
        assertTrue(before.body().contains("\"plugins\":[]"), "启动时应无插件：" + before.body());

        // 装上插件后重扫——服务无需重启
        Path jar = writePluginJar(dir);
        HttpResponse<String> reloaded = post("/api/plugins");
        assertEquals(200, reloaded.statusCode(), reloaded.body());
        assertTrue(reloaded.body().contains("示例插件"), reloaded.body());
        assertTrue(reloaded.body().contains("\"sha256\":"), "应带来源哈希：" + reloaded.body());

        // 卸载后再重扫
        Files.delete(jar);
        assertTrue(post("/api/plugins").body().contains("\"plugins\":[]"), "卸载后应不再列出");

        assertEquals(200, get("/api/health").statusCode(), "重载期间服务一直可用");
    }

    @Test
    void servesFrontendPageAndAssets(@TempDir Path dir) throws Exception {
        start(dir);

        HttpResponse<String> index = get("/");
        assertEquals(200, index.statusCode());
        assertTrue(index.headers().firstValue("Content-Type").orElse("").startsWith("text/html"),
                index.headers().map().toString());
        assertTrue(index.body().contains("hermitix-seed"), index.body());
        assertTrue(index.body().contains("/app.js"), "页面应引用前端脚本");

        HttpResponse<String> js = get("/app.js");
        assertEquals(200, js.statusCode());
        assertTrue(js.headers().firstValue("Content-Type").orElse("")
                .startsWith("application/javascript"), js.headers().map().toString());
        assertTrue(js.body().contains("/api/scripts"), "前端脚本应调用后端接口");
        assertTrue(js.body().contains("/api/params"), "前端脚本应支持改字段参数（人工微调）");
        assertTrue(js.body().contains("/api/generators"), "前端脚本应读取生成器参数自描述");

        HttpResponse<String> css = get("/style.css");
        assertEquals(200, css.statusCode());
        assertTrue(css.headers().firstValue("Content-Type").orElse("").startsWith("text/css"));

        // 单页应用：未匹配的路径回落到首页
        HttpResponse<String> unknown = get("/some/spa/route");
        assertEquals(200, unknown.statusCode());
        assertTrue(unknown.body().contains("hermitix-seed"), "未匹配路径应回落到首页");
    }

    @Test
    void paramsEndpointReadsAndWrites(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("p.groovy"), """
                dataset("客户") {
                    rows 3
                    field "年龄", type: "int", min: 1, max: 100
                }
                """, StandardCharsets.UTF_8);
        start(dir);

        String entity = java.net.URLEncoder.encode("客户", StandardCharsets.UTF_8);
        String field = java.net.URLEncoder.encode("年龄", StandardCharsets.UTF_8);
        String base = "/api/params?script=p.groovy&entity=" + entity + "&field=" + field;

        HttpResponse<String> before = get(base);
        assertEquals(200, before.statusCode(), before.body());
        assertTrue(before.body().contains("\"max\":100"), before.body());

        HttpResponse<String> after = post(base + "&key=max&value=200");
        assertEquals(200, after.statusCode(), after.body());
        assertTrue(after.body().contains("\"max\":200"), after.body());
        assertTrue(Files.readString(dir.resolve("p.groovy"), StandardCharsets.UTF_8)
                .contains("max: 200"), "应回写到脚本文件");
    }

    @Test
    void rejectsPathOutsideWorkspace(@TempDir Path dir) throws Exception {
        start(dir);
        HttpResponse<String> response = get("/api/scripts?name=../外面.groovy");
        assertEquals(400, response.statusCode(), response.body());
        assertTrue(response.body().contains("越出工作区"), response.body());
    }

    /**
     * 数字查询参数给错时要报「**参数必须是整数、当前值是什么**」。
     *
     * <p>早先是 NumberFormatException 直接冒到响应里，前端只收到
     * {@code For input string: "abc"}——不知道是哪个参数、该给什么，等于没提示。
     */
    @Test
    void badNumericParamSaysWhatWasWrong(@TempDir Path dir) throws Exception {
        start(dir);
        Path script = dir.resolve("p.groovy");
        Files.writeString(script, """
                dataset("d") {
                  rows 5
                  field "a", type: "seq", prefix: "X", width: 3
                }
                """, StandardCharsets.UTF_8);

        HttpResponse<String> response = post("/api/preview?script=p.groovy&rows=abc");
        assertEquals(400, response.statusCode(), response.body());
        assertTrue(response.body().contains("必须是整数"), response.body());
        assertTrue(response.body().contains("abc"), "应把用户给的值带出来：" + response.body());
    }

    /**
     * 脚本路径不存在必须是 **400**，不是 500。
     *
     * <p>实测：{@code scriptWithin} 之前，路径不存在时 {@code ScriptLoader} 抛
     * {@link UncheckedIOException}，被 {@code safe()} 归成 500「服务端错误」，
     * 而它本质是客户端传错参数。前端据此区分「用户输错」与「服务崩了」，
     * 混同会把人引向错误方向——CLI 对同样情况是 rc=2 + 明确提示，口径应一致。
     *
     * <p>顺带覆盖目录穿越：越界与双编码穿越都不得读到工作区外的文件。
     */
    @Test
    void missingScriptIsBadRequestNotServerError(@TempDir Path dir) throws Exception {
        writeScript(dir, "s.groovy");
        Files.writeString(dir.resolve("secret.txt"), "不应被读到", StandardCharsets.UTF_8);
        start(dir);

        HttpResponse<String> params = get("/api/params?script=%E4%B8%8D%E5%AD%98%E5%9C%A8.groovy&entity=%E8%AE%A2%E5%8D%95&field=orderNo");
        assertEquals(400, params.statusCode(), params.body());
        assertTrue(params.body().contains("不存在"), params.body());

        HttpResponse<String> preview = post("/api/preview?script=%E4%B8%8D%E5%AD%98%E5%9C%A8.groovy");
        assertEquals(400, preview.statusCode(), preview.body());

        // 目录穿越：无论明文 ../ 还是双编码 %252e%252e，都必须是 4xx 且拿不到工作区外内容
        for (String evil : new String[] {"../secret.txt", "..%2Fsecret.txt", "%2e%2e/secret.txt"}) {
            HttpResponse<String> r = get("/api/scripts?name=" + evil);
            assertTrue(r.statusCode() >= 400 && r.statusCode() < 500,
                    evil + " 应被拒（4xx），实际 " + r.statusCode() + "：" + r.body());
            assertTrue(!r.body().contains("不应被读到"), evil + " 不得读出工作区外内容：" + r.body());
        }
    }

    /**
     * **绝对路径**参数与 {@code ../} 是两条独立代码路径，必须各测各的。
     *
     * <p>{@code within()} 的 {@code workspace.resolve(absolute)} 在 Windows 上会
     * **整体替换**成那个绝对路径（而不是拼在后面），所以「会不会被放行」与
     * {@code ../} 的判断毫无关系。实测（构造指向工作区外文件的绝对路径）
     * 三种表示形式都被拦成 4xx，这条把它固化成回归。
     *
     * <p>注意断言只要求「拿不到工作区外内容」：有些形式会被判为「文件不存在」
     * （400）而不是「越出工作区」（400），两者都是正确的拒绝。
     */
    @Test
    void absolutePathParametersAreRejected(@TempDir Path dir) throws Exception {
        writeScript(dir, "s.groovy");
        Path outside = Files.createTempFile("web-outside", ".txt");
        Files.writeString(outside, "绝对路径也不得被读到", StandardCharsets.UTF_8);
        start(dir);

        String abs = outside.toString().replace("\\", "/");
        for (String evil : new String[] {
                abs,                                  // C:/.../x.txt
                "/" + abs,                            // 多一个前导斜杠
                dir.getParent().resolve("../" + outside.getFileName()).toString()
                        .replace("\\", "/")}) {       // 含 .. 的绝对路径
            for (String endpoint : new String[] {"/api/scripts?name=", "/api/artifacts?dir="}) {
                HttpResponse<String> r = get(endpoint + java.net.URLEncoder.encode(
                        evil, java.nio.charset.StandardCharsets.UTF_8));
                assertTrue(r.statusCode() >= 400 && r.statusCode() < 500,
                        evil + " 经 " + endpoint + " 应被拒，实际 " + r.statusCode());
                assertTrue(!r.body().contains("绝对路径也不得被读到"),
                        evil + " 不得读出工作区外内容：" + r.body());
            }
        }
    }

    /**
     * 未登记的 {@code /api/} 路径必须是 **404 + JSON**，不能落进前端页面。
     *
     * <p>实测（修前）：{@code /api/typoooo}、乃至**文档里写着但还没实现**的
     * {@code /api/infer} / {@code /api/dicts}，全部匹配不到具体端点，于是落进
     * {@code /} 那个前端兜底——返回 **200 + text/html 的页面**。
     * API 调用方拿到的是 HTML：前端按 JSON 解析直接炸，且完全看不出是「路径写错了」
     * 还是「服务没实现」。属于「静默给出错答案」家族：连报错都没有。
     *
     * <p>另一个副作用：文档承诺的接口没实现时**没有任何信号**——现在至少是个诚实的 404。
     */
    @Test
    void unknownApiPathReturnsJson404NotFrontendPage(@TempDir Path dir) throws Exception {
        writeScript(dir, "s.groovy");
        start(dir);

        // /api/infer 不在这列里了：2026-11-15 已实现（本类 inferEndpoint* 那几条守着它）
        for (String path : new String[] {"/api/typoooo", "/api/dicts"}) {
            HttpResponse<String> r = get(path);
            assertEquals(r.statusCode(), 404, path + " 应返回 404，实际 " + r.statusCode());
            String contentType = r.headers().firstValue("Content-Type").orElse("");
            assertTrue(contentType.startsWith("application/json"),
                    path + " 应返回 JSON 而不是前端页面，实际 Content-Type=" + contentType);
            assertTrue(r.body().contains(path), "报错应点名是哪条路径：" + r.body());
            assertTrue(r.body().contains("error"), "应是 {\"error\":...} 结构：" + r.body());
        }
    }

    /**
     * 已登记的接口不受兜底影响（回归）：404 只给**未登记**的路径。
     *
     * <p>这条防的是「兜底注册早了/匹配规则变了」——那种改动会让所有
     * {@code /api/x} 一起 404，而本用例会先红。
     */
    @Test
    void registeredApiPathsStillReachTheirHandlers(@TempDir Path dir) throws Exception {
        writeScript(dir, "s.groovy");
        start(dir);

        assertTrue(get("/api/health").statusCode() == 200);
        assertTrue(get("/api/scripts").statusCode() == 200);
        assertTrue(get("/api/generators").statusCode() == 200);
        assertTrue(get("/api/plugins").statusCode() == 200);
        // 缺参数的路径是 400（路由在、参数不够），不是 404（路由不存在）
        assertEquals(400, get("/api/preview").statusCode());
        assertEquals(400, get("/api/params").statusCode());
    }

    /**
     * docs/18 §6 点名的接口必须真的登记着（不是 404、不是落进前端页面）。
     *
     * <p>2026-11-15 实测：那份端点表写的是一套 RESTful 路径参数形态
     * （{@code /api/scripts/{id}}、{@code /api/infer}、{@code /api/workspaces}…），
     * **一条都没实现**——而敲过去拿到的是 200 + text/html 的前端页面，
     * 连个 404 都没有。属于「文档承诺了做不到的事」家族（docs/26 §20~§25）
     * 的 Web 版：用户照文档敲，得到一份 HTML，完全看不出哪儿错了。
     *
     * <p>本测试只查危险方向（文档有点、服务没有）；反向由人工 review 保证
     * （服务可以有不进文档的接口）。判定口径：**已登记的**路由对 GET 返回
     * 200 或 400（路由在，可能缺参数）；**未登记的**落进 404 JSON 兜底。
     * 故「非 404」就是「登记了」。
     */
    @Test
    void everyEndpointDocumentedInDocs18IsRegistered(@TempDir Path dir) throws Exception {
        writeScript(dir, "s.groovy");
        start(dir);

        java.nio.file.Path doc = java.nio.file.Paths.get("docs", "18-Web端设计与接口规范.md");
        assertTrue(java.nio.file.Files.exists(doc), "找不到 " + doc.toAbsolutePath());

        // 只认「已实现」表：那张表以 **实际登记的接口** 起头，到 `>` 引用块为止
        java.util.List<String> paths = new java.util.ArrayList<>();
        boolean inTable = false;
        for (String line : java.nio.file.Files.readAllLines(doc,
                java.nio.charset.StandardCharsets.UTF_8)) {
            if (line.contains("**实际登记的接口**")) {
                inTable = true;
                continue;
            }
            if (!inTable) {
                continue;
            }
            if (line.startsWith(">")) {
                break;                  // 表后的引用块是订正说明，不再有点名的路径
            }
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\\|\\s*`(/api/[A-Za-z]+)`")
                    .matcher(line);
            if (m.find()) {
                paths.add(m.group(1));
            }
        }
        assertTrue(paths.size() >= 8,
                "应解析出八个已登记接口，实际 " + paths + "——docs/18 §6 的表可能被改坏了");

        for (String path : paths) {
            HttpResponse<String> r = get(path);
            assertTrue(r.statusCode() != 404,
                    path + " 登记在 docs/18 §6，服务却返回 404（要么补实现，要么改文档）");
            String ct = r.headers().firstValue("Content-Type").orElse("");
            assertTrue(ct.startsWith("application/json"),
                    path + " 应回 JSON，实际 Content-Type=" + ct + " body=" + r.body());
        }
    }

    /**
     * {@code POST /api/infer}：上传样例字节 → 反推结论 + 草稿。
     *
     * <p>Web 端的反推能力此前是空的（docs/18 §6 点过名、服务没实现），
     * 用户只能装个 CLI。这条把 CLI 的 {@code hermitix-seed infer} 搬到 Web 上——
     * 判定复用 {@code InferService}，与 CLI 同一条路，行为不会分叉。
     *
     * <p>用例打的是**真 HTTP**（起服务、发 POST、读 body），不是调方法——
     * 参数绑定、方法校验、响应结构都只有在真链路上才可能错。
     */
    @Test
    void inferEndpointReturnsColumnsAndDraft(@TempDir Path dir) throws Exception {
        writeScript(dir, "s.groovy");
        start(dir);

        String csv = "C0001,张三,10.00\nC0002,李四,99.99\n";
        HttpResponse<String> r = post("/api/infer?name=客户.csv",
                csv.getBytes(StandardCharsets.UTF_8));

        assertEquals(200, r.statusCode(), r.body());
        String body = r.body();
        assertTrue(body.contains("\"sampleType\":\"fixed\"") || body.contains("\"sampleType\":\"delimited\""),
                "应给出机读类型：" + body);
        assertTrue(body.contains("\"draft\""), "应带回草稿脚本文本：" + body);
        assertTrue(body.contains("\"columns\""), "应带回逐列结论：" + body);
        assertTrue(body.contains("\"sample\""), "应告诉用户样例落到哪儿了：" + body);
        // 样例真的落盘了（响应里那个路径）
        String samplePath = body.replaceAll("(?s).*\"sample\":\"([^\"]+)\".*", "$1");
        assertTrue(Files.isRegularFile(dir.resolve(samplePath)),
                "样例应落盘：" + samplePath);
        assertEquals(csv, Files.readString(dir.resolve(samplePath), StandardCharsets.UTF_8),
                "落盘内容应与上传逐字节一致");
    }

    /**
     * 文件名带路径分隔符要拒——那等于让浏览器往工作区任意位置写文件
     * （与 {@link #rejectsPathOutsideWorkspace} 同一类边界，只是入口换成了上传）。
     */
    @Test
    void inferRejectsPathSeparatorsInName(@TempDir Path dir) throws Exception {
        writeScript(dir, "s.groovy");
        start(dir);

        for (String evil : new String[] {"../外面.csv", "a/b.csv", "\\a.csv"}) {
            HttpResponse<String> r = post("/api/infer?name="
                    + java.net.URLEncoder.encode(evil, java.nio.charset.StandardCharsets.UTF_8),
                    "a,b\n".getBytes(StandardCharsets.UTF_8));
            assertTrue(r.statusCode() >= 400 && r.statusCode() < 500,
                    evil + " 应被拒，实际 " + r.statusCode());
        }
        Path samples = dir.resolve(".hermitix-seed");
        assertTrue(!Files.exists(samples) || Files.list(samples).findAny().isEmpty(),
                "被拒的上传不应留下任何文件（连目录都不该有）");
    }

    /** 空请求体要说明白「该发什么」——别抛一句 IO 异常原文。 */
    @Test
    void inferWithEmptyBodyExplainsWhatToSend(@TempDir Path dir) throws Exception {
        writeScript(dir, "s.groovy");
        start(dir);

        HttpResponse<String> r = post("/api/infer?name=x.csv", new byte[0]);
        assertEquals(400, r.statusCode());
        assertTrue(r.body().contains("请求体"), r.body());
    }

    /**
     * {@code type=db} 在 Web 上**刻意不支持**：那要数据库连接串与凭据，
     * 等于让浏览器连任意数据库（docs/18 §10）。报错要把手伸向 CLI 那条路。
     */
    @Test
    void inferOnWebRejectsDbTypePointingToCli(@TempDir Path dir) throws Exception {
        writeScript(dir, "s.groovy");
        start(dir);

        HttpResponse<String> r = post("/api/infer?type=db&name=x.csv",
                "a,b\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(400, r.statusCode());
        assertTrue(r.body().contains("--type db"), "应指向 CLI 的用法：" + r.body());
        assertTrue(r.body().contains("--url"), "应带上 CLI 的关键参数：" + r.body());
        assertTrue(r.body().contains("连接串"), "提示要说清要喂给 CLI 的是什么：" + r.body());
    }
}
