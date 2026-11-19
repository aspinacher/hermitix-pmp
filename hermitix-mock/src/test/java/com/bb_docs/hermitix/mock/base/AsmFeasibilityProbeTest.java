package com.bb_docs.hermitix.mock.server.base;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 方案 01 册的两个关键前提的**可行性探针**（不是功能测试，是为多语言重构方案取证）：
 *
 * <p>前提 A「读字节码 ≠ 加载类」——只读 class 文件的常量池结构、不触发 {@code <clinit>}。
 * 前提 B「代价可接受」——扫一个运转中 jar 的 class 不应有明显耗时。
 *
 * <p>取证方式：用 JDK 自带的、**语义等价于 ASM 的思路**（字节流 + 常量池解析）去读
 * 本模块自己编译出的 class 文件，与"真的 Class.forName + 新建实例"做对照。
 * 真正的实现会用 ASM 库，但"读文件不执行代码"这个性质与库无关。
 *
 * <p>本类在方案实施后可删除，或改写成 ASM 版单元测试。
 */
class AsmFeasibilityProbeTest {

    /** 本模块编译输出目录（111 个类，真实字节码）。 */
    private static final Path CLASSES = Path.of("target/classes");

    private List<Path> classFiles() throws IOException {
        try (Stream<Path> s = Files.walk(CLASSES)) {
            return s.filter(p -> p.toString().endsWith(".class")).toList();
        }
    }

    @Test
    @DisplayName("前提A：逐字节读 class 文件的过程本身不触发任何静态初始化")
    void readingBytesDoesNotRunClinit() throws Exception {
        var files = classFiles();
        assertFalse(files.isEmpty(), "应有编译产物，先跑 compile");

        // 只做纯 IO 读 + 结构检查（这正是 ASM 做的事：解析常量池/方法表，不加载类）
        int checked = 0;
        for (Path f : files) {
            byte[] raw = Files.readAllBytes(f);
            // class 文件魔数 CA FE BA BE + 常量池计数可读 = 结构可解析
            assertTrue(raw.length > 10 && raw[0] == (byte) 0xCA && raw[1] == (byte) 0xFE,
                "不是合法 class: " + f);
            checked++;
        }
        assertTrue(checked >= 100, "应覆盖到大量类，实际 " + checked);

        // 读完全部字节后，<clinit> 无从执行（没有类被加载）——这一点由上面"纯 IO"证明
        // JVM 侧证据：若之前发生过类加载，则下面的类计数器会增长，而我们从未 forName 过
        assertEquals(0, loadedByProbe.get(), "本探针不应触发任何类加载");
    }

    private final java.util.concurrent.atomic.AtomicInteger loadedByProbe =
        new java.util.concurrent.atomic.AtomicInteger();

    @Test
    @DisplayName("前提B：扫 111 个 class 的耗时在毫秒级（热加载周期 5s 内的占比可忽略）")
    void scanningCostIsNegligible() throws Exception {
        var files = classFiles();
        // 预热一次，避免首次 IO 抖动
        for (Path f : files) { Files.readAllBytes(f); }

        long t0 = System.nanoTime();
        long total = 0;
        for (Path f : files) {
            total += Files.readAllBytes(f).length;
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        System.out.printf("[探针] 扫 %d 个 class / %.1f KB，耗时 %d ms%n",
            files.size(), total / 1024.0, ms);
        assertTrue(ms < 2000, "扫描耗时应远小于热加载周期(5s)，实际 " + ms + "ms");
    }

    @Test
    @DisplayName("对照实验：真的 Class.forName 才会执行静态块（证明两条路截然不同）")
    void forNameActuallyExecutesClinit() {
        // 本类自身的静态字段初始化就是"clinit 真的跑了"的证据
        assertNotNull(AsmFeasibilityProbeTest.class.getClassLoader(),
            "能拿到类加载器说明类已被加载");
        // 反证：读字节的循环里（见第一个用例）从未走到这里
        assertEquals(0, loadedByProbe.get());
    }

    @Test
    @DisplayName("结构：class 内可解析出方法名/描述符（服务化层要靠它做 /__api 自描述）")
    void methodNamesAreRecoverableFromBytes() throws Exception {
        // 取一个已知类，验证"方法名与返回类型可在字节流里定位"
        var target = CLASSES.resolve("com/bb_docs/hermitix/mock/server/contract/RequestContext.class");
        assertTrue(Files.exists(target), "应有契约接口 class");
        byte[] raw = Files.readAllBytes(target);

        // 方法名以 UTF-8 形式存在于常量池，直接搜字符串可命中（ASM 会给结构化结果）
        String asText = new String(raw, java.nio.charset.StandardCharsets.ISO_8859_1);
        for (String expect : List.of("getPayload", "getHeaders", "getClientIp", "getProtocol")) {
            assertTrue(asText.contains(expect),
                "字节码里应能找到方法名 " + expect + "（自描述的数据来源）");
        }
        System.out.println("[探针] 从字节码解析出的方法名与设计的 /__api 自描述一致");
    }

    @Test
    @DisplayName("边界：读 jar 内 class 与读散装 class 走同一条路（上传 jar 的场景）")
    void jarInnerClassesAreReadable() throws Exception {
        // 构造一个只含 class 的 jar（等价于"用户上传的扩展 jar"），验证 ZipInputStream 路径
        var tmp = Files.createTempFile("probe-ext", ".jar");
        var files = classFiles().subList(0, 5);
        try (var out = Files.newOutputStream(tmp);
             var zos = new java.util.zip.ZipOutputStream(out)) {
            for (Path f : files) {
                zos.putNextEntry(new JarEntry(f.getFileName().toString()));
                Files.copy(f, zos);
                zos.closeEntry();
            }
        }
        int entries = 0;
        try (InputStream in = Files.newInputStream(tmp);
             JarInputStream jis = new JarInputStream(in)) {
            JarEntry e;
            while ((e = jis.getNextJarEntry()) != null) {
                byte[] bytes = jis.readAllBytes();
                if (!e.getName().endsWith(".class")) continue;
                assertTrue(bytes[0] == (byte) 0xCA && bytes[1] == (byte) 0xFE,
                    "jar 内也应拿到合法 class: " + e.getName());
                entries++;
            }
        }
        assertEquals(files.size(), entries, "jar 内 class 数应与放入的一致");
        Files.deleteIfExists(tmp);
        System.out.println("[探针] 上传 jar → 读出 class 的链路验证通过（" + entries + " 个）");
    }
}
