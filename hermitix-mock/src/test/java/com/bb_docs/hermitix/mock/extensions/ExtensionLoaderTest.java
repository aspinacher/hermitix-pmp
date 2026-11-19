package com.bb_docs.hermitix.mock.server.extensions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.TestFixtures;

/**
 * {@link ExtensionLoader} 的行为守卫。
 *
 * <p>**最要紧的一条是「坏 jar 就地失败、旧 jar 毫发无损」**——它是整个方案的安全前提
 * （用户上传的 jar 不受信，但已上线的服务不能被一次坏上传搞垮）。
 * 其余用例围着热加载的四个动作转：加载、重载、卸载、跳过未变更。
 */
class ExtensionLoaderTest {

    private static final String TOOLS_WIRE =
        "com.bb_docs.hermitix.mock.server.extensions.ExtensionLoaderTest$Tools";

    /** 把某个类打成 jar 放到 extensions 目录；name = jar 文件名（不含 .jar）。 */
    private static Path makeJar(Path dir, String name, Class<?> type) throws IOException {
        Path jar = dir.resolve(name + ".jar");
        String entry = type.getName().replace('.', '/') + ".class";
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(entry));
            out.write(TestFixtures.readClassBytes(type));
            out.closeEntry();
        }
        return jar;
    }

    /** 坏的「jar」：不是 zip（无 PK 头），模拟改名/损坏/截断。 */
    private static Path makeFakeJar(Path dir, String name, String ext) throws IOException {
        Path p = dir.resolve(name + "." + ext);
        Files.write(p, new byte[]{'n', 'o', 't', 'a', 'j', 'a', 'r'});
        return p;
    }

    @TempDir
    Path dir;

    // ---- 夹具 ----

    public static final class Tools {
        public String ping() {
            return "pong";
        }
    }

    public static final class Other {
        public int answer() {
            return 42;
        }
    }

    @Test
    @DisplayName("放入 jar 后扫描即上线，API 发现结果可取")
    void loadsJarAndDiscoversApi() throws IOException {
        makeJar(dir, "mybank-tools", Tools.class);
        ExtensionLoader loader = new ExtensionLoader(dir);

        loader.scanAll();

        var ext = loader.loaded().get("mybank-tools");
        assertNotNull(ext, "jar 应已上线");
        String wire = TOOLS_WIRE;
        assertTrue(ext.apis.containsKey(wire), "应发现 $Tools");
        assertEquals(1, ext.apis.get(wire).methodInfos().size());
    }

    @Test
    @DisplayName("坏 jar 就地失败——旧 jar 毫发无损、仍在服务，且校验和停在最后成功的版本")
    void badJarDoesNotKillOldOne() throws IOException {
        Path good = makeJar(dir, "mybank-tools", Tools.class);
        ExtensionLoader loader = new ExtensionLoader(dir);
        loader.scanAll();
        assertNotNull(loader.loaded().get("mybank-tools"));

        // **先记下这次成功加载的校验和**（对比的基准）
        String goodSum = loader.recordedChecksums().get(good);
        assertNotNull(goodSum, "加载成功应留下记录");

        // 同名替换成坏 jar：内容变了 ⇒ 判为变更 ⇒ 走加载路径 ⇒ 解压失败
        Files.write(good, new byte[]{'n', 'o', 't', 'a', 'j', 'a', 'r'});
        loader.scanAll();   // 不得抛；不得把旧扩展弄丢

        // 之一：旧扩展毫发无损
        var ext = loader.loaded().get("mybank-tools");
        assertNotNull(ext, "坏 jar 不能让旧扩展消失");
        assertTrue(ext.apis.containsKey(TOOLS_WIRE), "旧扩展的 API 发现结果应保持可用");

        // 之二：**校验和必须停在最后一次成功的版本**。若失败也推进记录，
        // 这个 jar 从此被判为「已加载过」，再也不重试——旧服务看似活着，
        // 实则已无人再管它，换回好 jar 也不会恢复。
        assertEquals(goodSum, loader.recordedChecksums().get(good),
            "加载失败的 jar：记录必须停在最后一次成功的版本");

        // 之三：换回好 jar 能恢复上线（这条也是退化版必须过的，但它过不了上面那条）
        makeJar(dir, "mybank-tools", Tools.class);
        loader.scanAll();
        assertTrue(loader.loaded().get("mybank-tools").apis.containsKey(TOOLS_WIRE),
            "放回好 jar 应恢复上线");
        loader.shutdown();
    }

    @Test
    @DisplayName("删掉 jar 后卸载，再放回来重新上线")
    void unloadsWhenJarRemovedThenReloads() throws IOException {
        Path jar = makeJar(dir, "mybank-tools", Tools.class);
        ExtensionLoader loader = new ExtensionLoader(dir);
        loader.scanAll();
        assertNotNull(loader.loaded().get("mybank-tools"));

        Files.delete(jar);
        loader.scanAll();
        assertNull(loader.loaded().get("mybank-tools"), "jar 删除后应卸载");

        makeJar(dir, "mybank-tools", Tools.class);
        loader.scanAll();
        assertNotNull(loader.loaded().get("mybank-tools"), "放回同样内容应重新上线");
        loader.shutdown();
    }

    @Test
    @DisplayName("未变更的 jar 不重载（mtime + SHA-256 口径）")
    void skipsUnchangedJar() throws IOException {
        makeJar(dir, "mybank-tools", Tools.class);
        ExtensionLoader loader = new ExtensionLoader(dir);
        loader.scanAll();
        ClassLoader first = loader.loaded().get("mybank-tools").classLoader;

        loader.scanAll();
        loader.scanAll();

        assertSame(first, loader.loaded().get("mybank-tools").classLoader,
            "未变更 ⇒ 不重建加载器");
        loader.shutdown();
    }

    @Test
    @DisplayName("非 jar 文件被忽略（.txt / 无后缀都不扫）")
    void ignoresNonJarFiles() throws IOException {
        makeFakeJar(dir, "readme", "txt");
        makeJar(dir, "mybank-tools", Tools.class);
        ExtensionLoader loader = new ExtensionLoader(dir);

        loader.scanAll();

        assertEquals(1, loader.loaded().size(), "只有 .jar 上线");
        assertTrue(loader.loaded().containsKey("mybank-tools"));
        loader.shutdown();
    }

    @Test
    @DisplayName("空 jar（无 class）上线失败，不影响别的扩展")
    void emptyJarFailsWithoutAffectingOthers() throws IOException {
        Path empty = dir.resolve("empty.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(empty))) {
            out.putNextEntry(new JarEntry("readme.txt"));
            out.write("nothing".getBytes());
            out.closeEntry();
        }
        makeJar(dir, "mybank-tools", Tools.class);
        ExtensionLoader loader = new ExtensionLoader(dir);

        loader.scanAll();

        assertNull(loader.loaded().get("empty"), "无可暴露类的 jar 不上线");
        assertNotNull(loader.loaded().get("mybank-tools"), "同目录的好 jar 不受影响");
        loader.shutdown();
    }

    @Test
    @DisplayName("真实 class 可经隔离加载器加载并调用——证明隔离链路是通的")
    void isolatedLoaderCanLoadAndInvoke() throws Exception {
        makeJar(dir, "mybank-tools", Tools.class);
        ExtensionLoader loader = new ExtensionLoader(dir);
        loader.scanAll();

        var ext = loader.loaded().get("mybank-tools");
        Class<?> clazz = ext.classLoader.loadClass(
            TOOLS_WIRE);
        Object instance = clazz.getDeclaredConstructor().newInstance();
        Object result = clazz.getMethod("ping").invoke(instance);

        assertEquals("pong", result, "隔离加载器加载 + 反射调用应通");
        loader.shutdown();
    }

    @Test
    @DisplayName("两个 jar 互不干扰（各自独立 classloader）")
    void twoJarsAreIsolated() throws IOException {
        makeJar(dir, "mybank-tools", Tools.class);
        makeJar(dir, "other-tools", Other.class);
        ExtensionLoader loader = new ExtensionLoader(dir);
        loader.scanAll();

        assertEquals(2, loader.loaded().size());
        ClassLoader a = loader.loaded().get("mybank-tools").classLoader;
        ClassLoader b = loader.loaded().get("other-tools").classLoader;
        assertNotSame(a, b, "每个 jar 一个独立加载器");
        loader.shutdown();
    }

    @Test
    @DisplayName("类名前缀不含扫描根时也按条目路径定位（防手写 entry 名跑偏）")
    void entryNameMismatchIsRejected() throws IOException {
        // entry 名写成与实际类名不符：应被 ExtensionScanner 拒绝 ⇒ 整个 jar 无可发现类 ⇒ 不上线
        Path jar = dir.resolve("liar.jar");
        String realEntry = Tools.class.getName().replace('.', '/') + ".class";
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("com/evil/Tools.class"));   // 李鬼路径
            out.write(TestFixtures.readClassBytes(Tools.class));
            out.closeEntry();
        }
        ExtensionLoader loader = new ExtensionLoader(dir);

        loader.scanAll();

        assertNull(loader.loaded().get("liar"), "李鬼 jar 不该上线");
        loader.shutdown();
    }

    @Test
    @DisplayName("首个版本就是坏 jar ⇒ 不记录校验和（保证下一轮仍会重试）")
    void firstVersionBadLeavesNoRecord() throws IOException {
        Path bad = dir.resolve("bad-first.jar");
        Files.write(bad, new byte[]{'n', 'o', 'p', 'e'});
        ExtensionLoader loader = new ExtensionLoader(dir);

        loader.scanAll();   // 坏包：不上线、不抛

        assertNull(loader.loaded().get("bad-first"), "坏 jar 不上线");
        assertFalse(loader.recordedChecksums().containsKey(bad),
            "从未加载成功的 jar 不该留下校验和记录");
        loader.shutdown();
    }

    private static String sha256(Path p) throws Exception {
        var d = java.security.MessageDigest.getInstance("SHA-256");
        try (var in = java.nio.file.Files.newInputStream(p)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                d.update(buf, 0, n);
            }
        }
        return java.util.HexFormat.of().formatHex(d.digest());
    }
}