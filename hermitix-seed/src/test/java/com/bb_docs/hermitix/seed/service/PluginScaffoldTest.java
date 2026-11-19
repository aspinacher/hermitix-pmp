package com.bb_docs.hermitix.seed.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 插件骨架生成。 */
class PluginScaffoldTest {

    @Test
    void createsGeneratorSkeleton(@TempDir Path dir) throws Exception {
        Path pluginDir = dir.resolve("demo");
        PluginScaffold.Result result = PluginScaffold.create(pluginDir, "com.example.demo", "示例插件", "generator");

        assertEquals("com.example.demo.DemoGenerator", result.entrypoint());
        assertTrue(Files.exists(pluginDir.resolve("plugin.json")));
        assertTrue(Files.exists(pluginDir.resolve("src/main/java/com/example/demo/DemoGenerator.java")));
        assertTrue(Files.exists(pluginDir.resolve("README.md")));

        String json = Files.readString(pluginDir.resolve("plugin.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"hermitix-seedApi\": \"1.x\""), json);
        assertTrue(json.contains("com.example.demo.DemoGenerator"), json);
        assertTrue(json.contains("\"provides\": [\"generator\"]"), json);

        String source = Files.readString(
                pluginDir.resolve("src/main/java/com/example/demo/DemoGenerator.java"), StandardCharsets.UTF_8);
        assertTrue(source.contains("implements Generator"), source);
        assertTrue(source.contains("ctx.rng()"), "骨架应提示用 ctx.rng() 而非全局随机");
    }

    @Test
    void createsSinkSkeleton(@TempDir Path dir) throws Exception {
        PluginScaffold.Result result = PluginScaffold.create(dir.resolve("out"), "com.example.out", "输出插件", "sink");

        assertEquals("com.example.out.OutSink", result.entrypoint());
        String source = Files.readString(
                dir.resolve("out/src/main/java/com/example/out/OutSink.java"), StandardCharsets.UTF_8);
        assertTrue(source.contains("implements Sink"), source);
    }

    /**
     * 骨架 README 不许向 sink 作者许诺 params() 会自动进表单。
     *
     * <p>{@code Sink.params()} 至今没有任何调用方（见 docs/26 §13.1），
     * 输出端参数在界面上不可配。早先 README 对两种插件**一律**写着
     * 「覆盖 params()，GUI/Web 会据此自动生成表单」——那是给 Generator 的话，
     * 照着做的 sink 作者等于白写，且没有任何提示。
     */
    @Test
    void sinkReadmeDoesNotPromiseParamsSelfDescription(@TempDir Path dir) throws Exception {
        PluginScaffold.create(dir.resolve("s"), "com.example.s", "sink 插件", "sink");
        String sinkReadme = Files.readString(dir.resolve("s/README.md"), StandardCharsets.UTF_8);

        assertTrue(sinkReadme.contains("Sink.params()"),
                "应点明 sink 的 params() 现状：" + sinkReadme);
        assertFalse(sinkReadme.contains("GUI/Web 会据此自动生成表单"),
                "不许向 sink 作者许诺不存在的表单：" + sinkReadme);
    }

    /** 反证：generator 的 README 仍要保留那句承诺（别为了修 sink 把真的也删了）。 */
    @Test
    void generatorReadmeKeepsParamsPromise(@TempDir Path dir) throws Exception {
        PluginScaffold.create(dir.resolve("g"), "com.example.g", "生成插件", "generator");
        String readme = Files.readString(dir.resolve("g/README.md"), StandardCharsets.UTF_8);

        assertTrue(readme.contains("GUI/Web 会据此自动生成表单"), readme);
        assertFalse(readme.contains("Sink.params()"),
                "generator 的 README 不该出现 sink 专属说明：" + readme);
        assertTrue(readme.contains("ctx.rng()"),
                "generator 仍需看到「用 ctx.rng() 而非全局随机」：" + readme);
    }

    /**
     * 「生成器必须纯」只对 Generator 成立；sink 没有 {@code rng()} 也没有行号，
     * 读到那句只会困惑。sink 该看到的是**流式写盘**的提醒。
     */
    @Test
    void readmeAdviceIsScopedToPluginKind(@TempDir Path dir) throws Exception {
        PluginScaffold.create(dir.resolve("gen"), "com.example.g", "生成插件", "generator");
        PluginScaffold.create(dir.resolve("sink"), "com.example.s", "输出插件", "sink");

        String gen = Files.readString(dir.resolve("gen/README.md"), StandardCharsets.UTF_8);
        String sink = Files.readString(dir.resolve("sink/README.md"), StandardCharsets.UTF_8);

        assertTrue(gen.contains("生成器必须**纯**"), gen);
        assertFalse(sink.contains("生成器必须**纯**"),
                "别把生成器的纯函数要求塞给 sink 作者：" + sink);
        assertTrue(sink.contains("流式逐行"),
                "sink 该看到写盘方式的提醒：" + sink);
    }

    @Test
    void rejectsUnknownType(@TempDir Path dir) {
        assertThrows(IllegalArgumentException.class,
                () -> PluginScaffold.create(dir.resolve("x"), "com.example.x", "x", "未知类型"));
    }

    /**
     * {@code --id} 会被原样当成 Java 包名，非法值必须在**生成前**就拒掉。
     *
     * <p>实测 {@code plugin new --id com.acme.my-plugin} 返回 rc=0，
     * 却生成 {@code package com.acme.my-plugin;}，要到编译期才炸
     * （"需要';'"）——用户离真正的病因已经很远。连字符/空格/空值/数字开头都是。
     * 中文反而合法（Java 允许 Unicode 包名），不拒。
     */
    @Test
    void rejectsIllegalPluginIdInsteadOfEmittingUncompilableCode(@TempDir Path dir) {
        assertThrows(IllegalArgumentException.class,
                () -> PluginScaffold.create(dir.resolve("a"), "com.acme.my-plugin", "x", "generator"),
                "连字符（最常见的笔误）必须拒");
        assertThrows(IllegalArgumentException.class,
                () -> PluginScaffold.create(dir.resolve("b"), "com acme", "x", "generator"),
                "空格必须拒");
        assertThrows(IllegalArgumentException.class,
                () -> PluginScaffold.create(dir.resolve("c"), "com.9acme", "x", "generator"),
                "数字开头必须拒");
        assertThrows(IllegalArgumentException.class,
                () -> PluginScaffold.create(dir.resolve("d"), "", "x", "generator"),
                "空 id 必须拒");

        // 合法 id 不受影响
        PluginScaffold.Result ok = PluginScaffold.create(
                dir.resolve("ok"), "com.acme.ok", "合法插件", "generator");
        assertEquals("com.acme.ok.OkGenerator", ok.entrypoint());
    }

    /** {@code --name} 里的引号不得把 plugin.json 写成坏 JSON。 */
    @Test
    void pluginDescriptorStaysValidJsonWhenNameHasQuotes(@TempDir Path dir) throws Exception {
        PluginScaffold.Result result = PluginScaffold.create(
                dir.resolve("q"), "com.acme.q", "我的\"插件\"", "generator");

        String text = Files.readString(result.dir().resolve("plugin.json"), StandardCharsets.UTF_8);
        assertDoesNotThrow(() -> new org.yaml.snakeyaml.Yaml().load(text),
                "descriptor 必须是合法 JSON，实际：" + text);
    }

    /**
     * 脚手架的 {@code type()} 必须是小写标识，不能是类名。
     *
     * <p>内置输出端的 type 都是小写标识（{@code fixed-file}/{@code csv}/{@code jdbc}）。
     * 骨架却曾直接返回类名——生成 {@code type: "TicketGenerator"}，既难看也与契约不一致。
     *
     * <p>这条一度「修过」却没落地：那次提交的说明里写了改 type()，但 diff 里
     * 一个相关改动都没有（见 docs/28 §二十二的说明）。所以这里补测试钉住它。
     */
    @Test
    void scaffoldTypeIsLowercaseIdentifierNotClassName(@TempDir Path dir) throws Exception {
        PluginScaffold.Result gen = PluginScaffold.create(
                dir.resolve("g"), "com.acme.ticket", "票据", "generator");
        assertEquals("ticket", typeOf(gen), "Generator 的 type 应去掉 Generator 后缀并小写首字母");

        PluginScaffold.Result sink = PluginScaffold.create(
                dir.resolve("s"), "com.acme.jsonl", "JSONL", "sink");
        assertEquals("jsonl", typeOf(sink), "Sink 的 type 应去掉 Sink 后缀并小写首字母");
    }

    private static String typeOf(PluginScaffold.Result result) throws Exception {
        Path src = Files.walk(result.dir())
                .filter(p -> p.getFileName().toString().endsWith(".java"))
                .findFirst().orElseThrow();
        String code = Files.readString(src, StandardCharsets.UTF_8);
        return code.lines()
                .filter(l -> l.contains("return \""))
                .map(l -> l.substring(l.indexOf('"') + 1, l.lastIndexOf('"')))
                .findFirst().orElseThrow();
    }
}
