package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 插件加载器：读插件描述、校验 API 版本、注册 SPI 实现。 */
class PluginLoaderTest {

    private static Path writePluginJar(Path dir, String api, Class<?> entry) throws Exception {
        return writePluginJar(dir, api, entry, StandardCharsets.UTF_8);
    }

    private static Path writePluginJar(Path dir, String api, Class<?> entry,
                                       java.nio.charset.Charset charset) throws Exception {
        String json = "{\"id\":\"com.example.demo\",\"name\":\"示例插件\",\"version\":\"1.0.0\","
                + "\"hermitix-seedApi\":\"" + api + "\",\"entrypoints\":[\"" + entry.getName() + "\"]}";
        Path plugins = dir.resolve("plugins");
        Files.createDirectories(plugins);
        Path jar = plugins.resolve("demo.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry("META-INF/hermitix/plugin.json"));
            zip.write(json.getBytes(charset));
            zip.closeEntry();
            String resource = "/" + entry.getName().replace('.', '/') + ".class";
            try (InputStream in = entry.getResourceAsStream(resource)) {
                zip.putNextEntry(new ZipEntry(entry.getName().replace('.', '/') + ".class"));
                zip.write(in.readAllBytes());
                zip.closeEntry();
            }
        }
        return plugins;
    }

    /**
     * GBK 写的 {@code plugin.json} 必须读出中文名，而不是 U+FFFD。
     *
     * <p>descriptor 是**第三方作者**写的，编码不由我们控制。实测按 UTF-8 读时
     * 插件照常加载成功、功能完全正常，但 name 永久变乱码——每一处插件清单里都是，
     * 且不报错（{@code new String(bytes, UTF_8)} 默认 REPLACE）。这类"只坏显示"
     * 的缺陷最难被发现，因为**没有任何功能测试会红**。
     */
    @Test
    void gbkDescriptorKeepsChineseName(@TempDir Path dir) throws Exception {
        Path plugins = writePluginJar(dir, "1.x", com.example.plugin.TestPluginGenerator.class,
                java.nio.charset.Charset.forName("GBK"));
        GeneratorRegistry generators = new GeneratorRegistry();
        SinkRegistry sinks = new SinkRegistry();

        PluginLoader.Report report = new PluginLoader().load(List.of(plugins), generators, sinks);

        assertEquals(1, report.loaded().size(), report.skipped().toString());
        assertEquals("示例插件", report.loaded().get(0).name(),
                "GBK 描述的中文名应正确解出，而非替换字符");
        assertFalse(report.loaded().get(0).name().contains("�"),
                "名称含替换字符即编码读错：" + report.loaded().get(0).name());
        // 注册功能不能因为改编码读取而受影响（我第一版就把它弄成 0 项）
        assertTrue(report.loaded().get(0).registered() > 0,
                "加载成功就应注册到生成器：" + report.loaded().get(0).registered());
        assertTrue(generators.types().contains("测试生成器"), "生成器应真的注册上");
    }

    @Test
    void loadsGeneratorPluginFromJar(@TempDir Path dir) throws Exception {
        Path plugins = writePluginJar(dir, "1.x", com.example.plugin.TestPluginGenerator.class);
        GeneratorRegistry generators = new GeneratorRegistry();
        SinkRegistry sinks = new SinkRegistry();

        PluginLoader.Report report = new PluginLoader().load(List.of(plugins), generators, sinks);

        assertEquals(1, report.loaded().size());
        assertTrue(report.skipped().isEmpty(), report.skipped().toString());
        assertEquals("示例插件", report.loaded().get(0).name());
        assertEquals("测试生成器", generators.get("测试生成器").type(), "插件应已注册到生成器注册表");
    }

    @Test
    void rejectsIncompatibleApiVersion(@TempDir Path dir) throws Exception {
        Path plugins = writePluginJar(dir, "9.x", com.example.plugin.TestPluginGenerator.class);

        PluginLoader.Report report = new PluginLoader().load(List.of(plugins),
                new GeneratorRegistry(), new SinkRegistry());

        assertTrue(report.loaded().isEmpty(), "不兼容插件不应加载");
        assertEquals(1, report.skipped().size());
        assertTrue(report.skipped().get(0).contains("不兼容"), report.skipped().toString());
    }

    @Test
    void missingDirectoryIsNotAnError(@TempDir Path dir) {
        PluginLoader.Report report = new PluginLoader().load(List.of(dir.resolve("不存在")),
                new GeneratorRegistry(), new SinkRegistry());
        assertTrue(report.loaded().isEmpty());
        assertTrue(report.skipped().isEmpty(), "插件目录不存在应静默跳过");
    }

    @Test
    void recordsJarHashForProvenance(@TempDir Path dir) throws Exception {
        Path plugins = writePluginJar(dir, "1.x", com.example.plugin.TestPluginGenerator.class);
        PluginLoader.Report report = new PluginLoader().load(List.of(plugins),
                new GeneratorRegistry(), new SinkRegistry());
        assertEquals(64, report.loaded().get(0).sha256().length(), "应记录插件 JAR 的 SHA-256");
    }

    @Test
    void whitelistRejectsPluginOutsideIt(@TempDir Path dir) throws Exception {
        Path plugins = writePluginJar(dir, "1.x", com.example.plugin.TestPluginGenerator.class);
        PluginLoader.Report report = new PluginLoader().load(List.of(plugins),
                new GeneratorRegistry(), new SinkRegistry(),
                new PluginPolicy(true, Set.of("com.other.plugin")));

        assertTrue(report.loaded().isEmpty(), "白名单外插件不应加载");
        assertTrue(report.skipped().get(0).contains("白名单"), report.skipped().toString());
    }

    @Test
    void whitelistAllowsListedPlugin(@TempDir Path dir) throws Exception {
        Path plugins = writePluginJar(dir, "1.x", com.example.plugin.TestPluginGenerator.class);
        PluginLoader.Report report = new PluginLoader().load(List.of(plugins),
                new GeneratorRegistry(), new SinkRegistry(),
                new PluginPolicy(true, Set.of("com.example.demo")));
        assertEquals(1, report.loaded().size());
    }

    /**
     * 入口类不得落在内核包（{@code com.bb_docs.hermitix.*}）内。
     *
     * <p>插件 JAR 里放一个 {@code com/bb_docs/hermitix-seed/spi/Generator.class}，
     * {@code Class.forName(name, true, pluginLoader)} 就会在**插件加载器**里 defineClass 出
     * 这个类，与内核的同名类型构成两个互不相干的 Class 对象——类型错乱，且可骗过
     * instanceof 之外的判断。实测：加载器此前不拦这类名字，类已定义完才因构造器缺失报错。
     *
     * <p>校验必须在 {@code Class.forName} **之前**——真去加载了才拦，类已定义、副作用已发生。
     */
    @Test
    void rejectsEntrypointInKernelPackage(@TempDir Path dir) throws Exception {
        Path plugins = writeJarWithDescriptor(dir, """
                {"id":"hijack","name":"冒充内核","version":"1.0","hermitix-seedApi":"1.x",
                 "entrypoints":["com.bb_docs.hermitix.seed.spi.Generator"]}
                """);

        PluginLoader.Report report = new PluginLoader().load(List.of(plugins),
                new GeneratorRegistry(), new SinkRegistry());

        assertTrue(report.loaded().isEmpty(), "内核包内的入口类不应被加载");
        assertTrue(report.skipped().get(0).contains("内核包"), report.skipped().toString());
        assertTrue(report.skipped().get(0).contains("com.bb_docs.hermitix.seed.spi.Generator"),
                "报错应带上被拒的类名：" + report.skipped().get(0));
    }

    /** 用自定义描述内容造一个插件 JAR（不含任何 class，仅用于验证加载前校验）。 */
    private static Path writeJarWithDescriptor(Path dir, String descriptor) throws Exception {
        Path plugins = dir.resolve("plugins");
        Files.createDirectories(plugins);
        Path jar = plugins.resolve("hijack.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry("META-INF/hermitix/plugin.json"));
            zip.write(descriptor.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return plugins;
    }

    /**
     * NamingFunction / Validator / SampleParser **尚未接线**——这条测试把这个缺口钉住。
     *
     * <p>docs/06 §2 定义了 5 类 SPI、{@code plugin.json} 的 {@code provides} 也列了
     * {@code naming}/{@code validator}，但 {@code PluginLoader.register()} 只认
     * Generator 与 Sink。实测一个合法实现的 NamingFunction 插件得到：
     * {@code [跳过] ...入口类未实现已知 SPI}。
     *
     * <p>这里**不断言「应当全部能加载」**——那会逼人为三类契约造注册表，
     * 那是新增能力，不是修缺陷（已登记到 docs/26 待决策）。
     * 断言的是：接线状态与 docs/26 的登记表一致。日后补齐或下线任一类，
     * 必须先改 docs/26 再改这里，缺口不会静默漂移。
     */
    @Test
    void unwiredSpiKindsFailWithClearMessage(@TempDir Path dir) throws Exception {
        Path plugins = writePluginJar(dir, "1.x", com.example.plugin.TestPluginNamingFunction.class);
        // 该桩实现了 NamingFunction——一个 Generator/Sink 之外的合法 SPI
        PluginLoader.Report report = new PluginLoader().load(
                List.of(plugins), new GeneratorRegistry(), new SinkRegistry());

        assertEquals(0, report.loaded().size(), "NamingFunction 尚未接线，不应被当成加载成功");
        assertEquals(1, report.skipped().size(), report.skipped().toString());
        String reason = report.skipped().get(0);
        assertTrue(reason.contains("未实现已知 SPI"), "报错应指出是 SPI 不认识：" + reason);
        assertTrue(reason.contains("TestPluginNamingFunction"),
                "报错应带上入口类名，便于排查：" + reason);
    }

}
