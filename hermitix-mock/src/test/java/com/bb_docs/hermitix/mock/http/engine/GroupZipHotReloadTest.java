package com.bb_docs.hermitix.mock.server.http.engine;

import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.http.HttpRequestContext;
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext;
import io.netty.handler.codec.http.HttpMethod;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;
import com.bb_docs.hermitix.mock.server.testing.TxFixtures;

/**
 * 交易组 zip 热加载：**从 zip 中删掉的交易**应随重载一并移除路由。
 *
 * <p>原实现覆盖解压、从不清理解压目录 ⇒ 已删交易的旧文件（含 transaction.yaml）残留，
 * 下轮扫描把它重新注册——「删掉的交易还活着」。
 */
class GroupZipHotReloadTest {

    @TempDir
    Path tempRoot;

    private Path root() throws IOException {
        Path r = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(r);
        return r;
    }

    @Test
    @DisplayName("从 zip 删除交易后重载：该路由应消失，保留的仍可用")
    void removedTransactionIsUnregistered() throws IOException, InterruptedException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "alpha", TxFixtures.getYaml("GET", "/api/alpha"));
        TxFixtures.writeTx(root, "g", "beta", TxFixtures.getYaml("GET", "/api/beta"));
        ZipFixtures.zipGroup(root, "g", "alpha", "beta");

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            assertNotNull(engine.matchTransaction("/api/alpha", "GET"), "alpha 应注册");
            assertNotNull(engine.matchTransaction("/api/beta", "GET"), "beta 应注册");

            // 把 beta 移出 zip，但**保留其磁盘目录**（模拟解压残留）——旧实现不清解压目录，
            // 会把残留目录当交易重新注册，于是「删掉的交易还活着」。
            Thread.sleep(1100);
            ZipFixtures.zipGroup(root, "g", "alpha");
            engine.scanAll();

            assertNotNull(engine.matchTransaction("/api/alpha", "GET"), "alpha 应仍在");
            assertNull(engine.matchTransaction("/api/beta", "GET"),
                "beta 已从 zip 删除，路由不应残留");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("删除整组 zip 后重扫：该组路由被卸载（pruneMissingGroups）")
    void removingGroupZipUnloadsRoutes() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "alpha", TxFixtures.getYaml("GET", "/api/alpha"));
        ZipFixtures.zipGroup(root, "g", "alpha");

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            assertNotNull(engine.matchTransaction("/api/alpha", "GET"), "应已注册");
            Files.delete(root.resolve("g.zip"));
            engine.scanAll();
            assertNull(engine.matchTransaction("/api/alpha", "GET"), "组 zip 删除后路由应卸载");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("删除 _common.zip 后重扫：_common 解压目录被清理")
    void removingCommonZipCleansDir() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "alpha", TxFixtures.getYaml("GET", "/api/alpha"));
        ZipFixtures.zipGroup(root, "g", "alpha");
        // 造 _common.zip（含一个共享文件）
        Path c = root.resolve("_common");
        Files.createDirectories(c.resolve("lib"));
        Files.writeString(c.resolve("lib/shared.groovy"), "// shared\n");
        try (var zf = new java.util.zip.ZipOutputStream(Files.newOutputStream(root.resolve("_common.zip")))) {
            zf.putNextEntry(new java.util.zip.ZipEntry("lib/shared.groovy"));
            zf.write(Files.readAllBytes(c.resolve("lib/shared.groovy")));
            zf.closeEntry();
        }

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            Path unpackedCommon = root.resolve(".unpacked").resolve("_common");
            assertTrue(Files.exists(unpackedCommon), "_common 应被解压到 .unpacked/");
            Files.delete(root.resolve("_common.zip"));
            engine.scanAll();
            assertFalse(Files.exists(unpackedCommon),
                "删除 _common.zip 后应清理解压目录（否则公共脚本「删了还活着」）");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("非法组名（.zip）：被忽略，不波及脚本根目录，已有组仍注册")
    void invalidGroupNameIgnored() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "alpha", TxFixtures.getYaml("GET", "/api/alpha"));
        ZipFixtures.zipGroup(root, "g", "alpha");
        Files.writeString(root.resolve(".zip"), "junk");   // 组名将为空——旧实现会删根目录

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            assertNotNull(engine.matchTransaction("/api/alpha", "GET"), "已有组仍应注册");
            assertTrue(Files.exists(root.resolve("g.zip")), "非法组名不应清空脚本根目录（g.zip 应仍在）");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("坏组 zip 解压失败：旧组毫发无损、仍可编译执行（不被打成「加载器已关+源已删」）")
    void corruptGroupZipKeepsOldGroup() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "alpha", TxFixtures.getYaml("GET", "/api/alpha"));
        ZipFixtures.zipGroup(root, "g", "alpha");

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            assertNotNull(engine.matchTransaction("/api/alpha", "GET"));
            // 用垃圾覆盖 g.zip（非 zip）→ 解压失败
            Files.write(root.resolve("g.zip"), "not-a-zip".getBytes(StandardCharsets.UTF_8));
            engine.scanAll();   // 不应销毁旧组

            var m = engine.matchTransaction("/api/alpha", "GET");
            assertNotNull(m, "坏 zip 后旧组路由应仍在");
            HttpRequestContext req = new HttpRequestContext("/api/alpha", HttpMethod.GET,
                Map.of(), Map.of(), new byte[0], Map.of(), "127.0.0.1");
            HttpResponseContext resp = new HttpResponseContext();
            assertDoesNotThrow(() -> m.transaction().execute(req, resp),
                "旧组应仍可编译执行（此前旧实现会因源目录已被删而失败）");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("坏 _common.zip：组被清空后能在同一轮扫描内重建（路由不丢）")
    void corruptCommonZipRebuildsGroups() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "alpha", TxFixtures.getYaml("GET", "/api/alpha"));
        ZipFixtures.zipGroup(root, "g", "alpha");
        Files.writeString(root.resolve("_common.zip"), "not-a-zip");   // 坏 _common

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            assertNotNull(engine.matchTransaction("/api/alpha", "GET"),
                "坏 _common 解压失败后，组仍应能在本轮重建（清空组+失败不能导致路由永久消失）");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("非法组名（..zip → 组名『.』）：被忽略，合法组不受影响")
    void invalidGroupNameDotIgnored() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "alpha", TxFixtures.getYaml("GET", "/api/alpha"));
        ZipFixtures.zipGroup(root, "g", "alpha");
        Files.writeString(root.resolve("..zip"), "junk");   // 去后缀后组名为 "."

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        try {
            assertDoesNotThrow(engine::scanAll, "组名『.』应被忽略，不抛");
            assertNotNull(engine.matchTransaction("/api/alpha", "GET"), "合法组仍应注册");
            assertTrue(engine.allGroups().stream().noneMatch(g -> g.name.equals(".")),
                "『.』不应成为组: " + engine.allGroups().stream().map(g -> g.name).toList());
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("zip-slip：组 zip 里的 `../` 条目被拒（不写出解压目录之外）")
    void zipSlipRejected() throws IOException {
        Path root = root();
        Path zip = root.resolve("g.zip");
        try (var zf = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip))) {
            zf.putNextEntry(new java.util.zip.ZipEntry("../evil.txt"));
            zf.write("pwned".getBytes(StandardCharsets.UTF_8));
            zf.closeEntry();
        }

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        try {
            assertDoesNotThrow(engine::scanAll, "zip-slip 应被就地拒绝，不逃逸出扫描");
            assertFalse(Files.exists(root.resolve(".unpacked").resolve("evil.txt")),
                "恶意条目不得写出到解压目录之外");
            assertFalse(Files.exists(root.getParent().resolve("evil.txt")),
                "更不得写到脚本根之上");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("脚本根是文件（非目录）：构造不抛、扫描直接返回")
    void scriptRootIsFile() throws IOException {
        Path file = tempRoot.resolve("not-a-dir");
        Files.writeString(file, "x");   // 占位成普通文件

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(file.toString());
        engine.setHotReloadEnabled(false);
        try {
            assertDoesNotThrow(engine::scanAll, "非目录脚本根应直接返回，不抛");
            assertTrue(engine.allGroups().isEmpty(), "非目录不应注册任何组");
        } finally {
            engine.close();
        }
    }
}