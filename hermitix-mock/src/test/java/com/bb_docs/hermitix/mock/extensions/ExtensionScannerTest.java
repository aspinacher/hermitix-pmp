package com.bb_docs.hermitix.mock.server.extensions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.TestFixtures;

/**
 * {@link ExtensionScanner} 的行为守卫。
 *
 * <p>夹具在测试内现建（写 .class 进 jar）——不依赖仓库外的二进制，
 * 也不受「编译产物被 clean 掉」影响。用例对应《01》§4 的暴露规则主线：
 * **public 且不是 Object 自带方法 ⇒ 暴露**。
 */
class ExtensionScannerTest {

    /** 夹具：一个 public 实例方法、一个 public static、一个 private、一个 byte[] 方法。 */
    static final class Tools {
        public String ping() {
            return "pong";
        }

        public static void version() {
        }

        public byte[] rawEcho(byte[] in) {
            return in;
        }

        private String hidden() {
            return "不该被暴露";
        }
    }

    /** 声明一个类并打成 jar，返回 jar 路径。 */
    private static Path buildJar(Path dir, Class<?> type) throws IOException {
        String entryName = type.getName().replace('.', '/') + ".class";
        Path jar = dir.resolve(type.getSimpleName() + ".jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(entryName));
            out.write(TestFixtures.readClassBytes(type));
            out.closeEntry();
        }
        return jar;
    }

    /** 夹具 jar 的路径（与 {@link #buildJar} 同名规则一致，供读回用）。 */
    private static Path jarPath(Path dir, Class<?> type) {
        return dir.resolve(type.getSimpleName() + ".jar");
    }

    @TempDir
    Path dir;

    @Test
    @DisplayName("public 实例/static 暴露，private 与构造器不暴露")
    void exposesPublicOnly() throws IOException {
        Path jar = buildJar(dir, Tools.class);
        ExtensionScanner.ExtensionApi api = readFromJar(jar);

        assertEquals("com.bb_docs.hermitix.mock.server.extensions.ExtensionScannerTest$Tools", api.wireName());

        List<String> names = api.methodInfos().stream().map(ExtensionScanner.MethodInfo::name).toList();
        assertEquals(List.of("ping", "rawEcho", "version"), names, "按名字排序；hidden 不出现");
    }

    @Test
    @DisplayName("static 标志可区分——调用时才知道要不要传实例")
    void marksStatic() throws IOException {
        Path jar = buildJar(dir, Tools.class);
        ExtensionScanner.ExtensionApi api = readFromJar(jar);

        assertTrue(api.methodInfos().stream()
            .anyMatch(m -> m.name().equals("version") && m.isStatic()), "version 是 public static");
        assertTrue(api.methodInfos().stream()
            .anyMatch(m -> m.name().equals("ping") && !m.isStatic()), "ping 是 public 实例方法");
    }

    @Test
    @DisplayName("byte[] 方法描述符保留为 [B——base64 映射的依据（01 §4）")
    void keepsByteArrayDescriptor() throws IOException {
        ExtensionScanner.ExtensionApi api = readFromJar(buildJar(dir, Tools.class));

        ExtensionScanner.MethodInfo raw = api.methodInfos().stream()
            .filter(m -> m.name().equals("rawEcho")).findFirst().orElseThrow();
        assertEquals("([B)[B", raw.descriptor(), "描述符原样保留，由上层映射 base64");
    }

    @Test
    @DisplayName("坏字节码只返回 null——不抛，好让调用方走坏包路径")
    void rejectsGarbageWithoutThrowing() {
        assertNull(ExtensionScanner.scan(new byte[]{1, 2, 3, 4}, "com/x/Y.class"));
        assertNull(ExtensionScanner.scan(new byte[0], "com/x/Y.class"));
        assertDoesNotThrow(() -> ExtensionScanner.scan((byte[]) null, "com/x/Y.class") == null);
    }

    @Test
    @DisplayName("类名与 jar 条目路径不符时返回 null（防李鬼替换）")
    void rejectsPathMismatch() throws IOException {
        Path jar = buildJar(dir, Tools.class);
        byte[] bytes = readFromJarBytes(jar);

        assertNull(ExtensionScanner.scan(bytes, "com/other/Name.class"),
            "条目路径与真实类名不符 ⇒ 拒绝");
    }

    @Test
    @DisplayName("只有 private 方法的类不出现在服务清单里")
    void skipsClassWithNoPublicMethod() throws IOException {
        Path jar = buildJar(dir, PrivateOnly.class);
        assertNull(readFromJar(jar), "无 public 方法 ⇒ 不暴露");
    }

    static final class PrivateOnly {
        private int secret() {
            return 1;
        }
    }

    // ---- 夹具读取 ----

    private static ExtensionScanner.ExtensionApi readFromJar(Path jar) throws IOException {
        return ExtensionScanner.scan(readFromJarBytes(jar), entryName(jar));
    }

    private static byte[] readFromJarBytes(Path jar) throws IOException {
        try (var zf = new java.util.zip.ZipFile(jar.toFile())) {
            var e = zf.entries().nextElement();
            try (var in = zf.getInputStream(e)) {
                return in.readAllBytes();
            }
        }
    }

    private static String entryName(Path jar) throws IOException {
        try (var zf = new java.util.zip.ZipFile(jar.toFile())) {
            return zf.entries().nextElement().getName();
        }
    }

    /** 与 {@link OrderA} 方法集/签名全同，**只是书写顺序不同**。 */
    public static final class OrderB {
        public String o() { return "3"; }         // 挪到最前
        public String m(int x) { return "2"; }
        public String m() { return "1"; }
    }

    public static final class OrderA {
        public String m() { return "1"; }
        public String m(int x) { return "2"; }
        public String o() { return "3"; }
    }

    @Test
    @DisplayName("(name, descriptor) 排序：源码里挪方法位置不改变扫描顺序")
    void orderingSurvivesSourceReordering() throws IOException {
        // 重载编号（_2/_3）由这个排序决定，顺序抖动会让前端缓存的方法名全部错位。
        var a = ExtensionScanner.scan(readFromJarBytes(buildJar(dir, OrderA.class)),
            entryName(jarPath(dir, OrderA.class)));
        var b = ExtensionScanner.scan(readFromJarBytes(buildJar(dir, OrderB.class)),
            entryName(jarPath(dir, OrderB.class)));

        // 按 (name, descriptor)：m() < m(int) < o()——与书写顺序无关
        assertEquals(java.util.List.of("m", "m", "o"),
            a.methodInfos().stream().map(ExtensionScanner.MethodInfo::name).toList());
        assertEquals(
            a.methodInfos().stream().map(ExtensionScanner.MethodInfo::descriptor).toList(),
            b.methodInfos().stream().map(ExtensionScanner.MethodInfo::descriptor).toList(),
            "方法集相同、书写顺序不同 ⇒ 扫描顺序必须一致");
    }
}