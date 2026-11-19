package com.bb_docs.hermitix.seed.web;

import com.bb_docs.hermitix.seed.service.ProjectRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 系统 / 项目 / 迭代 API 的**真 HTTP** 集成测试（docs/33）。
 *
 * <p>起真服务、用 HttpClient 打：建项目、建迭代、切换、列清单——
 * 顺带验证**旧工作区零迁移**（无 systems.yaml 时 multi=false）。
 */
class ProjectApiTest {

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

    private HttpResponse<String> post(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url(path)))
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static void writeScript(Path dir, String name) throws Exception {
        Files.writeString(dir.resolve(name),
                "dataset(\"x\") {\n rows 2\n output \"f\", sink: \"csv\", path: \"x.csv\"\n}\n",
                StandardCharsets.UTF_8);
    }

    /** 旧工作区：API 说「不是多项目」，且 workspace 就是数据目录本身。 */
    @Test
    void legacyWorkspaceReportsSingleProject(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n");
        writeScript(dir, "s.groovy");
        start(dir);

        HttpResponse<String> r = get("/api/projects");
        assertEquals(200, r.statusCode(), r.body());
        assertTrue(r.body().contains("\"multi\":false"), r.body());
        assertTrue(r.body().contains("\"current\":\"default\""), r.body());
        assertTrue(r.body().contains("\"projects\":[\"default\"]"), r.body());
    }

    /**
     * 多项目全链路：建 systems.yaml → 建项目 → 建迭代 → 切换 → 清单生效。
     *
     * <p>注意「切换后本服务仍用旧 workspace」是刻意取舍（docs/33 §DKT-02）：
     * 指针落盘，**新启的服务**才按新指针走。这条只验证注册表侧的行为。
     */
    @Test
    void createProjectAndIterationOverHttp(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n");
        writeScript(dir, "s.groovy");
        // systems.yaml 是「多项目」开关：没有它就是旧工作区。
        // current 先指向真实存在的项目（createProject 会重写指针），
        // 否则启动即「没有项目」——那是对的（启动时报错好过运行后找不到）。
        Files.writeString(dir.resolve("systems.yaml"), "current: 种子项目\n");
        ProjectRegistry.at(dir).createProject("种子项目");
        start(dir);

        HttpResponse<String> created = post("/api/projects?name="
                + enc("订单平台"));
        assertEquals(200, created.statusCode(), created.body());
        assertTrue(created.body().contains("\"created\":\"订单平台\""), created.body());
        assertTrue(created.body().contains("\"current\":\"订单平台\""),
                "新建项目即成为当前项目：" + created.body());

        HttpResponse<String> iteration = post(
                "/api/iterations?project=" + enc("订单平台") + "&name=" + enc("V2.4"));
        assertEquals(200, iteration.statusCode(), iteration.body());
        assertTrue(iteration.body().contains("\"created\":\"V2.4\""), iteration.body());
        assertTrue(iteration.body().contains("\"iterations\":[\"202611\",\"V2.4\"]"),
                "迭代清单应含占位迭代与新迭代：" + iteration.body());

        HttpResponse<String> switched = post(
                "/api/iterations/current?project=" + enc("订单平台") + "&name=" + enc("202611"));
        assertEquals(200, switched.statusCode(), switched.body());
        assertTrue(switched.body().contains("\"switched\":\"202611\""), switched.body());
        assertTrue(switched.body().contains("\"current\":\"202611\""), switched.body());

        // 注册表落盘后，新启的服务读到同一指针
        server.stop();
        WebServer reopened = new WebServer(dir, 0);
        reopened.start();
        try {
            HttpResponse<String> again = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:"
                            + reopened.port() + "/api/iterations?project=" + enc("订单平台")))
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertTrue(again.body().contains("\"current\":\"202611\""),
                    "指针应跨进程持久：" + again.body());
        } finally {
            reopened.stop();
        }
    }

    /** 未知的二级路径要 400 说清可用动作，不是 404 落进前端页。 */
    @Test
    void unknownProjectActionIsRejectedClearly(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("systems.yaml"), "current: p\n");
        ProjectRegistry.at(dir).createProject("p");
        start(dir);
        HttpResponse<String> r = get("/api/projects/nonsense");
        assertEquals(400, r.statusCode());
        assertTrue(r.body().contains("未知的项目动作"), r.body());
    }

    private static String enc(String s) throws Exception {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    /**
     * 三层模型下脚本在 {@code scripts/} 子目录——列脚本与取详情都要找得到。
     *
     * <p>2026-11-15 实测抓到：建了迭代（骨架带 scripts/）后 /api/scripts 返回空，
     * 因为列表只扫迭代根目录。同时钉住旧工作区（脚本在根）不受影响。
     */
    @Test
    void scriptsUnderScriptsSubdirAreListedAndResolved(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n");
        Files.writeString(dir.resolve("systems.yaml"), "current: 订单平台\n");
        // 手工搭三层结构：迭代的 scripts/ 下放一个真脚本
        Path itDir = dir.resolve("projects").resolve("订单平台").resolve("iterations");
        Files.createDirectories(itDir.resolve("202601").resolve("scripts"));
        Files.writeString(itDir.resolve("202601").resolve("registry.yaml"), "current: 202601\n");
        Files.writeString(dir.resolve("projects").resolve("订单平台").resolve("registry.yaml"),
                "current: 202601\n");
        Files.writeString(itDir.resolve("202601").resolve("scripts").resolve("订单.groovy"),
                "dataset(\"订单\") {\n rows 3\n output \"表\", sink: \"csv\", path: \"a.csv\"\n}\n",
                StandardCharsets.UTF_8);
        start(dir);

        HttpResponse<String> list = get("/api/scripts");
        assertTrue(list.body().contains("订单.groovy"),
                "scripts/ 下的脚本必须被列出：" + list.body());

        HttpResponse<String> detail = get("/api/scripts?name=" + enc("订单.groovy"));
        assertEquals(200, detail.statusCode(), detail.body());
        assertTrue(detail.body().contains("\"name\":\"订单\""), detail.body());
    }

    /** 旧工作区（脚本就在迭代根、没有 scripts/ 子目录）必须继续可用——零迁移。 */
    @Test
    void legacyWorkspaceScriptsAtRootStillListed(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n");
        Files.writeString(dir.resolve("老脚本.groovy"),
                "dataset(\"x\") {\n rows 2\n output \"f\", sink: \"csv\", path: \"a.csv\"\n}\n",
                StandardCharsets.UTF_8);
        start(dir);   // 无 systems.yaml → 旧工作区

        HttpResponse<String> list = get("/api/scripts");
        assertTrue(list.body().contains("老脚本.groovy"),
                "旧工作区根目录的脚本必须仍能列出：" + list.body());
        assertEquals(200, get("/api/scripts?name=" + enc("老脚本.groovy")).statusCode());
    }
}
