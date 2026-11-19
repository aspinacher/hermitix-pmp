package com.bb_docs.hermitix.mock.server.http.engine;

import com.bb_docs.hermitix.mock.server.base.ScriptValidator.Mode;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.http.HttpRequestContext;
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext;
import io.netty.handler.codec.http.HttpMethod;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;
import com.bb_docs.hermitix.mock.server.testing.TxFixtures;

/**
 * 解压加载前的**脚本静态校验**（接在 {@link com.bb_docs.hermitix.mock.server.base.ScriptValidator} 后）：
 * 不合规脚本（死循环 / 语法错 / 危险调用）应被**挡在加载之外**，且不创伤正在服务的旧组。
 *
 * <p>复用「坏包安全路径」：先解压到 staging → 校验 → 通过才换新；不通过则清 staging、旧组毫发无损。
 */
class ScriptValidationLoadTest {

    @TempDir
    Path tempRoot;

    private static final String GOOD = """
        void execute(a, b) { b.setPayloadText("ok") }
        """;

    private Path root() throws IOException {
        Path r = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(r);
        return r;
    }

    private HttpGroovyScriptEngine engine(Path root) {
        HttpGroovyScriptEngine e = new HttpGroovyScriptEngine(root.toString());
        e.setHotReloadEnabled(false);
        return e;
    }

    // ===== 拦截 =====

    @Test
    @DisplayName("死循环脚本的组：被拒绝加载（无路由、无残留解压目录）")
    void infiniteLoopGroupRejected() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "bad", "spin").method("GET").path("/api/spin").script("void execute(a, b) { while (true) { } }\n").write();
        ZipFixtures.zipGroup(root, "bad", "spin");

        HttpGroovyScriptEngine engine = engine(root);
        try {
            engine.scanAll();
            assertTrue(engine.allGroups().isEmpty(), "死循环组不应被加载: " + engine.allGroups());
            assertNull(engine.matchTransaction("/api/spin", "GET"), "不应注册路由");
            assertFalse(Files.exists(root.resolve(".unpacked").resolve("bad")),
                "被拒组不应残留解压目录");
            assertNoStaging(root, "bad");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("语法错误脚本的组：被拒绝加载")
    void syntaxErrorGroupRejected() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "bad", "broken").method("GET").path("/api/broken").script("void execute(a, b) { if (true { } }\n").write();
        ZipFixtures.zipGroup(root, "bad", "broken");

        HttpGroovyScriptEngine engine = engine(root);
        try {
            engine.scanAll();
            assertTrue(engine.allGroups().isEmpty(), "语法错误组不应被加载");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("含 System.exit 的组：被拒绝加载")
    void dangerousCallGroupRejected() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "bad", "killer").method("GET").path("/api/kill").script("void execute(a, b) { System.exit(0) }\n").write();
        ZipFixtures.zipGroup(root, "bad", "killer");

        HttpGroovyScriptEngine engine = engine(root);
        try {
            engine.scanAll();
            assertTrue(engine.allGroups().isEmpty(), "含 System.exit 的组不应被加载");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("含 Runtime.halt 的组：同样被拒绝加载（引擎加载链上的端到端拦截）")
    void runtimeHaltGroupRejected() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "bad", "halter").method("GET").path("/api/halt").script("void execute(a, b) { Runtime.getRuntime().halt(1) }\n").write();
        ZipFixtures.zipGroup(root, "bad", "halter");

        HttpGroovyScriptEngine engine = engine(root);
        try {
            engine.scanAll();
            assertTrue(engine.allGroups().isEmpty(), "含 Runtime.halt 的组不应被加载");
            assertNull(engine.matchTransaction("/api/halt", "GET"), "不应注册路由");
            assertNoStaging(root, "bad");
        } finally {
            engine.close();
        }
    }

    // ===== 通过 =====

    @Test
    @DisplayName("合规脚本：正常加载并可执行")
    void validGroupLoads() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "g", "alpha").method("GET").path("/api/alpha").script(GOOD).write();
        ZipFixtures.zipGroup(root, "g", "alpha");

        HttpGroovyScriptEngine engine = engine(root);
        try {
            engine.scanAll();
            var match = engine.matchTransaction("/api/alpha", "GET");
            assertNotNull(match, "合规组应正常加载");
            var resp = new HttpResponseContext();
            assertDoesNotThrow(() -> match.transaction().execute(
                new HttpRequestContext("/api/alpha", HttpMethod.GET, Map.of(), Map.of(),
                    new byte[0], Map.of(), "127.0.0.1"), resp));
            assertEquals("ok", new String(resp.getResponseBytes()));
        } finally {
            engine.close();
        }
    }

    // ===== 旧组保护 =====

    @Test
    @DisplayName("热加载成不合规脚本：旧组毫发无损、仍可服务")
    void rejectedReloadKeepsOldGroup() throws IOException, InterruptedException {
        Path root = root();
        TxFixtures.tx(root, "g", "alpha").method("GET").path("/api/alpha").script(GOOD).write();
        ZipFixtures.zipGroup(root, "g", "alpha");

        HttpGroovyScriptEngine engine = engine(root);
        try {
            engine.scanAll();
            assertNotNull(engine.matchTransaction("/api/alpha", "GET"), "先加载合规组");

            // 用「死循环」内容替换同组脚本并重新打包（mtime 变化 ⇒ 触发重载）
            Thread.sleep(1100);
            TxFixtures.tx(root, "g", "alpha").method("GET").path("/api/alpha").script("void execute(a, b) { while (true) { } }\n").write();
            ZipFixtures.zipGroup(root, "g", "alpha");
            engine.scanAll();

            var match = engine.matchTransaction("/api/alpha", "GET");
            assertNotNull(match, "不合规重载被拒后，旧组路由应仍在");
            var resp = new HttpResponseContext();
            assertDoesNotThrow(() -> match.transaction().execute(
                new HttpRequestContext("/api/alpha", HttpMethod.GET, Map.of(), Map.of(),
                    new byte[0], Map.of(), "127.0.0.1"), resp), "旧组应仍可编译执行");
            assertEquals("ok", new String(resp.getResponseBytes()));
        } finally {
            engine.close();
        }
    }

    // ===== 模式 =====

    @Test
    @DisplayName("warn 模式：不合规也放行加载")
    void warnModeLoadsViolation() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "bad", "spin").method("GET").path("/api/spin").script("void execute(a, b) { while (true) { } }\n").write();
        ZipFixtures.zipGroup(root, "bad", "spin");

        HttpGroovyScriptEngine engine = engine(root);
        engine.setScriptValidationMode(Mode.WARN);
        try {
            engine.scanAll();
            assertNotNull(engine.matchTransaction("/api/spin", "GET"), "warn 模式应放行加载");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("off 模式：完全不做校验，放行加载")
    void offModeLoadsViolation() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "bad", "spin").method("GET").path("/api/spin").script("void execute(a, b) { while (true) { } }\n").write();
        ZipFixtures.zipGroup(root, "bad", "spin");

        HttpGroovyScriptEngine engine = engine(root);
        engine.setScriptValidationMode(Mode.OFF);
        try {
            engine.scanAll();
            assertNotNull(engine.matchTransaction("/api/spin", "GET"), "off 模式应放行加载");
        } finally {
            engine.close();
        }
    }

    // ===== _common 公共资源 =====

    @Test
    @DisplayName("_common.zip 含死循环脚本：被拒，各组不受影响、公共目录不落地")
    void invalidCommonRejectedWithoutAffectingGroups() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "g", "alpha").method("GET").path("/api/alpha").script(GOOD).write();
        ZipFixtures.zipGroup(root, "g", "alpha");

        // 造含死循环脚本的 _common.zip
        try (var zf = new java.util.zip.ZipOutputStream(Files.newOutputStream(root.resolve("_common.zip")))) {
            zf.putNextEntry(new java.util.zip.ZipEntry("lib/bad.groovy"));
            zf.write("class Bad { void spin() { while (true) { } } }\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zf.closeEntry();
        }

        HttpGroovyScriptEngine engine = engine(root);
        try {
            assertDoesNotThrow(engine::scanAll, "不合规 _common 应被就地拒绝，不逃逸出扫描");
            assertNotNull(engine.matchTransaction("/api/alpha", "GET"),
                "不合规 _common 不应影响各组的加载");
            assertFalse(Files.exists(root.resolve(".unpacked").resolve("_common")),
                "被拒的 _common 不应落地到解压目录");
            assertNoStaging(root, "_common");
        } finally {
            engine.close();
        }
    }

    /** 断言 `.unpacked/` 下没有该名字的 staging 残留目录。 */
    private void assertNoStaging(Path root, String prefix) throws IOException {
        Path unpacked = root.resolve(".unpacked");
        if (!Files.isDirectory(unpacked)) {
            return;
        }
        try (Stream<Path> list = Files.list(unpacked)) {
            List<String> leftovers = list.map(p -> p.getFileName().toString())
                .filter(n -> n.startsWith(prefix + ".staging-"))
                .toList();
            assertTrue(leftovers.isEmpty(), "不应残留 staging 目录: " + leftovers);
        }
    }
}