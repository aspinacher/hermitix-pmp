package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 自定义扩展的**端到端**验证（docs/06、docs/23）：
 * 用 SDK 生成插件骨架 → 编译 → 打成插件 JAR → 加载 → 在脚本里使用。
 *
 * <p>这条链路跑通，才说明「第三方可以自己扩展字段生成器」不是口号。
 */
class PluginExtensionEndToEndTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 8, 14, 30, 5);

    @Test
    void scaffoldedPluginCanBeCompiledPackagedLoadedAndUsed(@TempDir Path dir) throws Exception {
        // 1) 用 SDK 生成插件工程骨架
        PluginScaffold.Result scaffold = PluginScaffold.create(
                dir.resolve("myplugin"), "com.example.cus", "自定义生成器", "generator");
        Path source = scaffold.dir().resolve("src/main/java/com/example/cus/CusGenerator.java");
        assertTrue(Files.exists(source), "骨架应产出入口类源码");

        // 2) 编译骨架（用当前测试的 classpath，含 SPI 与 testkit）
        Path classes = dir.resolve("classes");
        Files.createDirectories(classes);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        int code = compiler.run(null, null, null,
                "-classpath", System.getProperty("java.class.path"),
                "-d", classes.toString(), source.toString());
        assertEquals(0, code, "SDK 生成的骨架应能直接编译通过");

        // 3) 打包成插件 JAR（plugin.json 进 META-INF/hermitix/）
        Path plugins = dir.resolve("ws/.hermitix-seed/plugins");
        Files.createDirectories(plugins);
        Path jar = plugins.resolve("cus.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry("META-INF/hermitix/plugin.json"));
            zip.write(Files.readString(scaffold.dir().resolve("plugin.json"), StandardCharsets.UTF_8)
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("com/example/cus/CusGenerator.class"));
            zip.write(Files.readAllBytes(classes.resolve("com/example/cus/CusGenerator.class")));
            zip.closeEntry();
        }

        // 4) 加载插件（装入「内置能力 + 插件」的正常注册表）
        GeneratorRegistry generators = DefaultPlugins.generators();
        SinkRegistry sinks = DefaultPlugins.sinks();
        PluginLoader.Report report = new PluginLoader().load(List.of(plugins), generators, sinks);
        assertEquals(1, report.loaded().size(), () -> report.skipped().toString());

        // 5) 在脚本里使用这个「第三方」生成器
        Path scriptFile = dir.resolve("ws/自定义.groovy");
        Files.writeString(scriptFile, """
                dataset("演示") {
                    rows 2
                    // 骨架的 type() 是小写标识（去掉 Generator 后缀），不是类名
                    field "自定义", type: "cus"
                    output "文件", sink: "csv", path: "{entity}.csv"
                }
                """, StandardCharsets.UTF_8);

        ScriptDef def = new ScriptLoader().load(scriptFile);
        RunResult result = new RunService(generators, sinks).run(def,
                new RunOptions(Map.of(), 1L, dir.resolve("ws/out"), null, NOW));

        String csv = Files.readString(result.files().get(0), StandardCharsets.UTF_8);
        assertTrue(csv.contains("示例值0"), csv);
        assertTrue(csv.contains("示例值1"), csv);
    }
}
