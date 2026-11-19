package com.bb_docs.hermitix.mock.server.war;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * WAR 挡板集成测试：构造最小 war（默认 Servlet + 静态资源），
 * EmbeddedWarRunner 挂载到独立端口，HTTP 请求验证 war 应用真实可服务。
 */
class WarIntegrationTest {

    @TempDir
    Path tempRoot;

    private Path warsDir;
    private EmbeddedWarRunner runner;

    @BeforeEach
    void setUp() throws IOException {
        warsDir = tempRoot.resolve("wars");
        Files.createDirectories(warsDir);
    }

    @AfterEach
    void tearDown() {
        if (runner != null) {
            runner.stopAll();
        }
    }

    /** 构造最小 war：web.xml + index.html + api/hello.txt（默认 Servlet 伺服，无 class）。 */
    private void writeDemoWar(String warName) throws IOException {
        writeDemoWarFile(warName, warName + ".war");
    }

    private void writeDemoWarFile(String warName, String fileName) throws IOException {
        try (var zf = new java.util.zip.ZipOutputStream(
            Files.newOutputStream(warsDir.resolve(fileName)))) {
            zf.putNextEntry(new java.util.zip.ZipEntry("WEB-INF/web.xml"));
            zf.write("""
                <?xml version="1.0" encoding="UTF-8"?>
                <web-app xmlns="http://xmlns.jcp.org/xml/ns/javaee" version="4.0">
                  <display-name>%s</display-name>
                </web-app>
                """.formatted(warName).getBytes());
            zf.closeEntry();
            zf.putNextEntry(new java.util.zip.ZipEntry("index.html"));
            zf.write(("<html><body>hello-from-" + warName + "</body></html>").getBytes());
            zf.closeEntry();
            zf.putNextEntry(new java.util.zip.ZipEntry("api/hello.txt"));
            zf.write(("stub-" + warName).getBytes());
            zf.closeEntry();
        }
    }

    private static HttpResponse<String> get(int port, String path) throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @DisplayName("war 部署：独立端口 ROOT context 真实可服务")
    void deploy_servesWar() throws Exception {
        writeDemoWar("warA");
        runner = new EmbeddedWarRunner(warsDir, 28900, Map.of("warA", 28901));
        runner.deployAll();

        // 等待端口就绪（Tomcat 启动为同步，deployAll 返回即已 start）
        HttpResponse<String> resp = get(28901, "/");
        assertEquals(200, resp.statusCode(), "war 应用应可访问");
        assertTrue(resp.body().contains("hello-from-warA"), "应返回 war 内容: " + resp.body());

        // 子路径静态资源
        HttpResponse<String> api = get(28901, "/api/hello.txt");
        assertEquals(200, api.statusCode());
        assertEquals("stub-warA", api.body().trim());
    }

    @Test
    @DisplayName("多个 war：各自独立端口互不干扰")
    void multiWar_isolatedPorts() throws Exception {
        writeDemoWar("warA");
        writeDemoWar("warB");
        runner = new EmbeddedWarRunner(warsDir, 28910, Map.of("warA", 28911, "warB", 28912));
        runner.deployAll();

        assertEquals("hello-from-warA", get(28911, "/").body().replace("<html><body>", "").replace("</body></html>", ""));
        assertEquals("hello-from-warB", get(28912, "/").body().replace("<html><body>", "").replace("</body></html>", ""));
    }

    @Test
    @DisplayName("未配置端口的 war：从 basePort 顺序分配")
    void defaultPort_sequential() throws Exception {
        writeDemoWar("autoPort");
        runner = new EmbeddedWarRunner(warsDir, 28920, Map.of());
        runner.deployAll();

        var states = runner.warStates();
        assertEquals(1, states.size(), "应部署一个 war");
        int port = (int) states.get(0).get("port");
        assertEquals(28920, port, "未配置端口应取 basePort");

        HttpResponse<String> resp = get(port, "/");
        assertEquals(200, resp.statusCode());
        assertTrue(resp.body().contains("hello-from-autoPort"));
    }

    @Test
    @DisplayName("热加载：war 文件变更后重启生效")
    void hotReload_updatedWar() throws Exception {
        writeDemoWar("reloadable");
        runner = new EmbeddedWarRunner(warsDir, 28930, Map.of("reloadable", 28931));
        runner.deployAll();
        assertTrue(get(28931, "/").body().contains("hello-from-reloadable"));

        // 更新 war 内容（写新的 index.html）
        Thread.sleep(50); // 确保 mtime 变化
        try (var zf = new java.util.zip.ZipOutputStream(
            Files.newOutputStream(warsDir.resolve("reloadable.war")))) {
            zf.putNextEntry(new java.util.zip.ZipEntry("WEB-INF/web.xml"));
            zf.write("""
                <?xml version="1.0" encoding="UTF-8"?>
                <web-app xmlns="http://xmlns.jcp.org/xml/ns/javaee" version="4.0"/>
                """.getBytes());
            zf.closeEntry();
            zf.putNextEntry(new java.util.zip.ZipEntry("index.html"));
            zf.write("<html><body>war-updated-content</body></html>".getBytes());
            zf.closeEntry();
        }

        runner.reloadChanged();
        HttpResponse<String> resp = get(28931, "/");
        assertTrue(resp.body().contains("war-updated-content"),
            "热加载后应返回新内容: " + resp.body());
    }

    @Test
    @DisplayName("大写扩展名 .WAR：也被识别并部署（扩展名大小写不敏感）")
    void uppercaseWarExtension_isDeployed() throws Exception {
        writeDemoWarFile("UPWAR", "UPWAR.WAR");
        runner = new EmbeddedWarRunner(warsDir, 28960, Map.of("UPWAR", 28961));
        runner.deployAll();

        assertEquals(1, runner.warStates().size(), ".WAR 应被识别: " + runner.warStates());
        assertTrue(get(28961, "/").body().contains("hello-from-UPWAR"));
    }

    @Test
    @DisplayName("热加载：mtime 不变、内容大小变（保留时间戳的替换）⇒ 仍重启")
    void hotReload_sameMtimeSizeChanged() throws Exception {
        writeDemoWar("sameMtime");
        Path war = warsDir.resolve("sameMtime.war");
        runner = new EmbeddedWarRunner(warsDir, 28970, Map.of("sameMtime", 28971));
        runner.deployAll();
        assertTrue(get(28971, "/").body().contains("hello-from-sameMtime"));
        FileTime mtime = Files.getLastModifiedTime(war);

        Thread.sleep(50);
        try (var zf = new java.util.zip.ZipOutputStream(Files.newOutputStream(war))) {
            zf.putNextEntry(new java.util.zip.ZipEntry("WEB-INF/web.xml"));
            zf.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<web-app xmlns=\"http://xmlns.jcp.org/xml/ns/javaee\" version=\"4.0\"/>").getBytes());
            zf.closeEntry();
            zf.putNextEntry(new java.util.zip.ZipEntry("index.html"));
            zf.write("<html><body>size-changed-with-same-mtime</body></html>".getBytes());
            zf.closeEntry();
        }
        Files.setLastModifiedTime(war, mtime);   // 内容变、mtime 复位到原值

        runner.reloadChanged();
        assertTrue(get(28971, "/").body().contains("size-changed-with-same-mtime"),
            "mtime 不变的替换也应被检测（比较大小）: " + get(28971, "/").body());
    }

    @Test
    @DisplayName("war 移除后停止；stopAll 全部停止")
    void stopAndCleanup() throws Exception {
        writeDemoWar("stoppable");
        runner = new EmbeddedWarRunner(warsDir, 28940, Map.of("stoppable", 28941));
        runner.deployAll();
        assertEquals(200, get(28941, "/").statusCode());

        Files.delete(warsDir.resolve("stoppable.war"));
        runner.reloadChanged();
        assertTrue(runner.warStates().isEmpty(), "war 移除后应无运行实例");

        // 端口应释放（Tomcat stop/destroy）
        runner.stopAll();
    }

    @Test
    @DisplayName("手动启停（W-3）：停后热扫描不拉起，重启复用原端口")
    void manualStopStart() throws Exception {
        writeDemoWar("manual");
        runner = new EmbeddedWarRunner(warsDir, 28950, Map.of("manual", 28951));
        runner.deployAll();
        assertEquals(200, get(28951, "/").statusCode());

        // 手动停止：状态清单可见（manualStopped=true）
        runner.stopWar("manual");
        var states = runner.warStates();
        assertEquals(1, states.size(), "被停 war 应保留在状态清单");
        assertEquals(Boolean.TRUE, states.get(0).get("manualStopped"), "应标记手动停止: " + states);

        // 热扫描不拉起手动停的 war
        runner.reloadChanged();
        states = runner.warStates();
        assertEquals(1, states.size());
        assertEquals(Boolean.TRUE, states.get(0).get("manualStopped"), "热扫描不应拉起手动停的 war");

        // 手动启动：复用原端口、恢复服务
        runner.startWar("manual");
        assertEquals(200, get(28951, "/").statusCode(), "重启后原端口应恢复服务");
        states = runner.warStates();
        assertEquals(1, states.size());
        assertEquals(Boolean.FALSE, states.get(0).get("manualStopped"), "重启后标记应清除");
    }

    @Test
    @DisplayName("手动停止后文件移除：停止记忆一并清除（startWar 应拒绝）")
    void manualStop_thenFileRemoved() throws Exception {
        writeDemoWar("gone");
        runner = new EmbeddedWarRunner(warsDir, 28980, Map.of("gone", 28981));
        runner.deployAll();
        runner.stopWar("gone");

        Files.delete(warsDir.resolve("gone.war"));
        runner.reloadChanged();

        assertTrue(runner.warStates().isEmpty(), "文件移除后状态清单应为空: " + runner.warStates());
        assertThrows(IllegalStateException.class, () -> runner.startWar("gone"),
            "文件已消失，startWar 应拒绝");
    }
}