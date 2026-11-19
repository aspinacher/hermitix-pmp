package com.bb_docs.hermitix.mock.server.http.engine;

import com.bb_docs.hermitix.mock.server.base.Group;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.http.HttpRequestContext;
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext;
import io.netty.handler.codec.http.HttpMethod;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Groovy 脚本引擎**热加载**专项单测（L-7，《平台公共/02》§6「热加载无专项单测」）。
 *
 * <p>覆盖三条**只有热加载才走得到**的路径：
 * <ol>
 *   <li>组 zip 内容变更 ⇒ 旧组关掉、重解压、新类加载器重建，路由指向新脚本；</li>
 *   <li>**{@code _common.zip} 变更 ⇒ 所有组重建**且仍用新公共资源（曾在此踩坑：只清 `groups`
 *       而没清「组 zip」的校验缓存 ⇒ 下轮把组 zip 判为「未变」而跳过 ⇒ **路由全丢**）；</li>
 *   <li>内容未变 ⇒ 不重建（mtime+SHA-256 守卫）。</li>
 * </ol>
 */
class GroovyScriptEngineHotReloadTest {

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private HttpGroovyScriptEngine engine;

    @BeforeEach
    void setUp() throws IOException {
        scriptRoot = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(scriptRoot);
    }

    @AfterEach
    void tearDown() {
        if (engine != null) {
            engine.close();   // 释放类加载器句柄，避免 Windows 锁住临时目录
        }
    }

    @Test
    @DisplayName("组 zip 变更：热加载到新脚本内容")
    void groupZipChangeIsPickedUp() throws Exception {
        writeGroupZip(engineGroup(), "v1");
        engine = newEngine();
        assertTrue(exec("/api/demo").contains("v1"), "首次扫描应加载 v1");

        writeGroupZip(engineGroup(), "v2");     // 直接覆盖同名 zip ⇒ 内容 SHA 变
        engine.scanAll();
        assertTrue(exec("/api/demo").contains("v2"), "组 zip 变更后应热加载到 v2");
    }

    @Test
    @DisplayName("_common.zip 变更：所有组重建且仍在新公共资源上（曾丢路由的回归）")
    void commonChangeRebuildsGroups() throws Exception {
        writeCommonZip("C1");
        writeCommonUsingGroupZip();
        engine = newEngine();
        assertTrue(exec("/api/demo").contains("C1"), "首次扫描：组用 _common 的 C1");

        writeCommonZip("C2");                   // 改公共资源
        engine.scanAll();

        // 关键：组**不能**因公共资源变更而消失（曾经 groups 被清空、组 zip 又被判「未变」跳过）
        assertNotNull(engine.matchTransaction("/api/demo", "GET"),
            "_common 变更后组必须被重建，路由不能丢");
        assertTrue(exec("/api/demo").contains("C2"), "组应基于新 _common 重建（C2）");
    }

    @Test
    @DisplayName("内容未变：不重建组（mtime+SHA-256 守卫）")
    void unchangedZipIsNotReloaded() throws Exception {
        writeGroupZip(engineGroup(), "v1");
        engine = newEngine();
        Group first = engine.allGroups().get(0);

        engine.scanAll();                       // 再扫一次，内容没变
        List<Group> after = engine.allGroups();
        assertEquals(1, after.size());
        assertSame(first, after.get(0), "内容未变时不应重建组（应复用同一 Group 实例）");
    }

    @Test
    @DisplayName("组 zip 被删：卸载组；同名 zip 原样放回：重新加载（L-3 孤儿校验缓存回归）")
    void removedThenReaddedGroupReloads() throws Exception {
        writeGroupZip(engineGroup(), "v1");
        engine = newEngine();
        assertNotNull(engine.matchTransaction("/api/demo", "GET"), "初始应加载");

        Files.delete(engineGroup());
        engine.scanAll();
        assertNull(engine.matchTransaction("/api/demo", "GET"), "组 zip 删除后路由应消失");

        writeGroupZip(engineGroup(), "v1");     // 内容与最初**完全一致**
        engine.scanAll();
        assertNotNull(engine.matchTransaction("/api/demo", "GET"),
            "同名 zip 原样放回应重新加载（孤儿校验缓存会让它被判「未变」而永不加载）");
    }

    // ===== 辅助 =====

    private Path engineGroup() {
        return scriptRoot.resolve("demo.zip");
    }

    private HttpGroovyScriptEngine newEngine() {
        HttpGroovyScriptEngine e = new HttpGroovyScriptEngine(scriptRoot.toString());
        e.setHotReloadEnabled(false);           // 单测里手动 scanAll，别起定时线程
        e.scanAll();
        return e;
    }

    private void writeGroupZip(Path zip, String marker) throws IOException {
        writeZip(zip, Map.of(
            "demo/transaction.yaml", "method: GET\npath: /api/demo\nmain: main.groovy\nentry: execute",
            "demo/main.groovy", "void execute(request, response) { response.json([v: '" + marker + "']) }"));
    }

    private void writeCommonZip(String tag) throws IOException {
        writeZip(scriptRoot.resolve("_common.zip"), Map.of(
            "CommonHelper.groovy", "class CommonHelper { static String tag() { return '" + tag + "' } }"));
    }

    private void writeCommonUsingGroupZip() throws IOException {
        writeZip(engineGroup(), Map.of(
            "demo/transaction.yaml", "method: GET\npath: /api/demo\nmain: main.groovy\nentry: execute",
            "demo/main.groovy",
            "void execute(request, response) { response.json([v: CommonHelper.tag()]) }"));
    }

    private static Path writeZip(Path zip, Map<String, String> entries) throws IOException {
        Files.createDirectories(zip.getParent());
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return zip;
    }

    private String exec(String path) throws Exception {
        MatchResult m = engine.matchTransaction(path, "GET");
        assertNotNull(m, "路由不存在: " + path);
        RequestContext req = new HttpRequestContext(path, HttpMethod.GET,
            Map.of(), Map.of(), new byte[0], Map.of(), "127.0.0.1");
        ResponseContext resp = new HttpResponseContext();
        m.transaction().execute(req, resp);
        return resp.getBody();
    }
}
