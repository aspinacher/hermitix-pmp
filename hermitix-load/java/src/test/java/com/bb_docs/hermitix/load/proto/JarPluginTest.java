package com.bb_docs.hermitix.load.proto;

import com.bb_docs.hermitix.load.proto.spi.DriverSpi;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import pluginfixture.BadAbiSpi;
import pluginfixture.EchoSpi;

/**
 * jar 协议插件 P0 契约测试（docs/协议插件/插件方案.md）：
 * 加载与记账 / 隔离边界 / 统一接缝（DriverHandle→PluginSession）互操作。
 *
 * <p>夹具 jar 在测试里现打（类文件取自测试 classpath，services 文件指到实现）。
 * 临时目录放系统临时区、收尾尽力删——隔离加载器持有 jar 句柄，Windows 上
 * 被锁的文件删不掉就留给临时目录（不污染仓库）。
 */
class JarPluginTest {

    private static final List<Path> tempDirs = new ArrayList<>();

    @AfterAll
    static void cleanup() {
        for (Path d : tempDirs) {
            try (var walk = Files.walk(d)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                        // 被类加载器锁住的 jar 删不掉就算了,在系统临时区不碍事。
                    }
                });
            } catch (Exception ignored) {
            }
        }
    }

    private static Path newDir() throws Exception {
        Path d = Files.createTempDirectory("jarplugtest");
        tempDirs.add(d);
        return d;
    }

    private static Path writeJar(Path dir, String name, String marker, Class<?> impl,
                                 Class<?>... extra) throws Exception {
        Manifest mf = new Manifest();
        Attributes ma = mf.getMainAttributes();
        ma.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (marker != null) {
            ma.putValue("hermitix-plugin", marker);
        }
        Path jar = dir.resolve(name);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), mf)) {
            putClass(out, impl);
            for (Class<?> c : extra) {
                putClass(out, c);
            }
            out.putNextEntry(new JarEntry("META-INF/services/com.bb_docs.hermitix.load.proto.spi.DriverSpi"));
            out.write(impl.getName().getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jar;
    }

    private static void putClass(JarOutputStream out, Class<?> c) throws Exception {
        String res = c.getName().replace('.', '/') + ".class";
        try (InputStream in = c.getClassLoader().getResourceAsStream(res)) {
            if (in == null) {
                throw new IllegalStateException("测试类资源缺失: " + res);
            }
            out.putNextEntry(new JarEntry(res));
            in.transferTo(out);
        }
    }

    @Test
    void loadsJarDriverAndTalksThroughUnifiedSeam() throws Exception {
        Path dir = newDir();
        writeJar(dir, "echo-plugin.jar", "true", EchoSpi.class);
        PluginRegistry r = PluginRegistry.loadFrom(dir);
        assertEquals(1, r.size());
        assertEquals("jar", r.kindOf("echo-test"));
        assertTrue(r.skipped().isEmpty());

        DriverHandle d = r.get("echo-test");
        assertEquals("echo-test", d.name());
        assertTrue(d.source().startsWith("jar "));
        long h = d.open(PluginDriver.SessionConfig.of("127.0.0.1:9", 1000, Map.of()));
        String resp = d.doOnce(h, "Action", Map.of("payload", "hi"));
        assertTrue(resp.contains("\"step\":\"Action\""));
        assertTrue(resp.contains("ep=127.0.0.1:9"));
        d.closeSession(h);
        d.closeSession(h); // 幂等
        assertThrows(IllegalStateException.class, () -> d.doOnce(h, "Action", Map.of()));
    }

    @Test
    void sessionSeamKeepsPluginSemantics() throws Exception {
        Path dir = newDir();
        writeJar(dir, "echo-plugin.jar", "true", EchoSpi.class);
        PluginRegistry r = PluginRegistry.loadFrom(dir);
        // PluginSession 只认 DriverHandle:jar 与 DLL 共用断线重连一次/关闭幂等的会话语义。
        try (PluginSession s = new PluginSession(r.get("echo-test"),
                PluginDriver.SessionConfig.of("127.0.0.1:9", 1000, Map.of()))) {
            String resp = s.doOnce("Action", Map.of("payload", "hi"));
            assertTrue(resp.contains("\"step\":\"Action\""));
        }
    }

    @Test
    void rejectsBadAbiAndRecordsIt() throws Exception {
        Path dir = newDir();
        Path jar = writeJar(dir, "bad.jar", "true", BadAbiSpi.class);
        assertThrows(IllegalStateException.class, () -> JarPluginDriver.loadAll(jar));
        PluginRegistry r = PluginRegistry.loadFrom(dir);
        assertEquals(0, r.size());
        assertTrue(r.skipped().containsKey("bad.jar"));
    }

    @Test
    void rejectsJarWithoutMarker() throws Exception {
        Path dir = newDir();
        writeJar(dir, "plain.jar", null, EchoSpi.class);
        PluginRegistry r = PluginRegistry.loadFrom(dir);
        assertEquals(0, r.size());
        assertTrue(r.skipped().containsKey("plain.jar"));
    }

    @Test
    void loaderBlocksEngineInternalsButAllowsSpi() throws Exception {
        Path dir = newDir();
        Path jar = writeJar(dir, "echo-plugin.jar", "true", EchoSpi.class);
        JarPluginDriver.Loader loader =
                new JarPluginDriver.Loader(new URL[]{jar.toUri().toURL()},
                        JarPluginDriver.class.getClassLoader());
        // 引擎内部类(白名单外)在委托与自带查找之前就被拒绝。
        assertThrows(ClassNotFoundException.class,
                () -> loader.loadClass("com.bb_docs.hermitix.load.agent.Runner"));
        assertThrows(ClassNotFoundException.class,
                () -> loader.loadClass("com.bb_docs.hermitix.load.proto.PluginDriver"));
        // SPI 与白名单类可见;实现类可从 jar 自带查找找到(类加载器是 Loader 本身)。
        assertEquals(loader, loader.findInJar("pluginfixture.EchoSpi").getClassLoader());
        assertDoesNotThrow(() -> loader.loadClass("com.bb_docs.hermitix.load.proto.spi.DriverSpi"));
    }
}
