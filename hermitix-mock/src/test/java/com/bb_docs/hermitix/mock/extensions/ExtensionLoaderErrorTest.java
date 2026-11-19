package com.bb_docs.hermitix.mock.server.extensions;

import com.bb_docs.hermitix.mock.server.testing.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ExtensionLoader 的错误路径补测（2026-11-17，solo 实测 40 行未覆盖）：
 * extensionOf 按服务名寻址（两态）/ 目录冒充 jar（isJarChanged 的 IO 兜底）/
 * zip-slip 安全拒绝 / 损坏 zip 中途失败清理 staging / 目录 entry 正常加载。
 * 不可达防御分支（非法 jar 名、SHA-256 不可用、URL 非法等）如实不测。
 */
class ExtensionLoaderErrorTest {

    @TempDir
    Path dir;

    /** 造一个有效扩展 jar（内含一个 public 类）。 */
    private void makeGoodJar(String name, Class<?> type) throws IOException {
        Path jar = dir.resolve(name + ".jar");
        String entry = type.getName().replace('.', '/') + ".class";
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(entry));
            out.write(TestFixtures.readClassBytes(type));
            out.closeEntry();
        }
    }

    private Path extensionsDir() {
        return dir;
    }

    @Test
    @DisplayName("extensionOf：按服务名命中所属扩展；未知服务返回 null")
    void extensionOfByServiceName() throws IOException {
        makeGoodJar("svc", ExtensionInvokerTest.Tools.class);
        var l = new ExtensionLoader(extensionsDir());
        l.scanAll();

        String svc = ExtensionInvokerTest.Tools.class.getName();
        var hit = l.extensionOf(svc);
        assertNotNull(hit, "按服务名应命中所属扩展");
        assertEquals("svc", hit.name, "命中的应是该 jar 的扩展");

        assertNull(l.extensionOf("no.such.Service"), "未知服务应返回 null");
        l.shutdown();
    }

    @Test
    @DisplayName("目录冒充 .jar：isJarChanged 的 IO 兜底生效，按坏包路径处理不炸")
    void directoryMasqueradingAsJar() throws IOException {
        Files.createDirectories(extensionsDir().resolve("dir-jar.jar"));
        var l = new ExtensionLoader(extensionsDir());
        assertDoesNotThrow(l::scanAll, "目录 jar 应走坏包路径,不抛");
        assertTrue(l.loaded().isEmpty(), "目录 jar 不应上线任何扩展");
    }

    @Test
    @DisplayName("zip-slip 拒绝：entry 越界不落盘、无扩展上线（安全）")
    void zipSlipRejected() throws IOException {
        Path evilJar = extensionsDir().resolve("evil.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(evilJar))) {
            zos.putNextEntry(new ZipEntry("../evil.txt"));
            zos.write("pwned".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        var l = new ExtensionLoader(extensionsDir());
        assertDoesNotThrow(l::scanAll, "zip-slip 应被 SecurityException 拒绝并走坏包路径");

        assertTrue(l.loaded().isEmpty(), "zip-slip jar 不应上线");
        assertFalse(Files.exists(extensionsDir().resolve("evil.txt")),
            "evil.txt 不得逃逸到扩展目录");
        assertFalse(Files.exists(extensionsDir().resolve("unpacked").resolve("evil.txt")),
            "evil.txt 不得落进解压目录");
    }

    @Test
    @DisplayName("损坏 zip（PK 头后内容坏）：中途失败清理 staging,旧扩展不受影响")
    void corruptZipMidwayCleansStaging() throws IOException {
        // 先上一个好扩展,验证「旧 jar 毫发无损」语义
        makeGoodJar("good", ExtensionInvokerTest.Tools.class);
        var l = new ExtensionLoader(extensionsDir());
        l.scanAll();
        assertEquals(1, l.loaded().size(), "好扩展应已上线");

        // 再放一个 PK 头有效但内容损坏的 jar
        Path bad = extensionsDir().resolve("bad-mid.jar");
        try (var out = Files.newOutputStream(bad)) {
            out.write(new byte[]{'P', 'K', 3, 4});   // PK 头
            out.write("garbage-not-a-zip-body".getBytes(StandardCharsets.UTF_8));
        }
        assertDoesNotThrow(l::scanAll, "坏 zip 应走坏包路径,不抛");

        assertEquals(1, l.loaded().size(), "坏包不得上线");
        assertNotNull(l.loaded().get("good"), "旧扩展应毫发无损");
        // staging 无残留
        try (var walk = Files.walk(extensionsDir().resolve("unpacked"))) {
            long stagingLeft = walk.filter(p -> p.getFileName().toString().contains(".staging-")).count();
            assertEquals(0, stagingLeft, "staging 应已清理");
        }
        l.shutdown();
    }

    @Test
    @DisplayName("目录 entry + 类文件混合：目录 entry 走 createDirectories,类正常发现")
    void directoryEntryInZip() throws IOException {
        Path mixed = extensionsDir().resolve("mixed.jar");
        String pkgDir = ExtensionInvokerTest.Tools.class.getName().replace('.', '/');
        pkgDir = pkgDir.substring(0, pkgDir.lastIndexOf('/') + 1);   // 包目录 entry
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mixed))) {
            zos.putNextEntry(new ZipEntry(pkgDir));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry(ExtensionInvokerTest.Tools.class.getName().replace('.', '/') + ".class"));
            zos.write(TestFixtures.readClassBytes(ExtensionInvokerTest.Tools.class));
            zos.closeEntry();
        }
        var l = new ExtensionLoader(extensionsDir());
        assertDoesNotThrow(l::scanAll);
        assertNotNull(l.loaded().get("mixed"), "含目录 entry 的 jar 应正常上线");
        assertTrue(l.discovery().containsKey(ExtensionInvokerTest.Tools.class.getName()),
            "类应被发现");
        l.shutdown();
    }
}