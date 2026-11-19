package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.CsvSink;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 产物核验（verify）与复现（replay）。 */
class VerifyReplayTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 8, 14, 30, 5);

    private static GeneratorRegistry generators() {
        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(new SeqGenerator());
        return registry;
    }

    private static SinkRegistry sinks() {
        SinkRegistry registry = new SinkRegistry();
        registry.register("csv", CsvSink::new);
        return registry;
    }

    private static RunResult runOnce(Path dir) throws Exception {
        Path scriptFile = dir.resolve("t.groovy");
        Files.writeString(scriptFile, """
                dataset("t") {
                    rows 3
                    field "a", type: "seq", prefix: "C", width: 4
                    output "o", sink: "csv", path: "{entity}.csv"
                }
                """, StandardCharsets.UTF_8);
        ScriptDef def = new ScriptLoader().load(scriptFile);
        return new RunService(generators(), sinks()).run(def,
                new RunOptions(Map.of(), 20261108L, dir.resolve("out"), null, NOW, scriptFile.toString()));
    }

    @Test
    void verifyPassesThenFailsAfterTamper(@TempDir Path dir) throws Exception {
        RunResult result = runOnce(dir);
        assertTrue(Verifier.verify(result.batchDir()).ok(), "刚产出应核验通过");

        Files.writeString(result.batchDir().resolve("t.csv"), "被篡改\n", StandardCharsets.UTF_8);
        assertFalse(Verifier.verify(result.batchDir()).ok(), "篡改后应核验不通过");
    }

    @Test
    void replayReproducesIdenticalContent(@TempDir Path dir) throws Exception {
        RunResult result = runOnce(dir);
        // 工作区即脚本所在目录（清单里的 script 记的是该目录下的 t.groovy）
        Replayer.Report report = new Replayer(generators(), sinks())
                .replay(result.batchDir(), dir.resolve("replay-out"), dir);
        assertTrue(report.ok(), () -> "复现应一致：" + report.notes());
    }

    /**
     * 清单记录的脚本被改成工作区之外的路径时必须拦下。
     *
     * <p>manifest.json 与产物一样是可改的；不复核路径就等于让「复现」变成
     * 「按 whoever 改过清单的人指定的脚本跑」。
     */
    @Test
    void replayRejectsScriptOutsideWorkspace(@TempDir Path dir) throws Exception {
        RunResult result = runOnce(dir);
        Path manifest = result.batchDir().resolve("manifest.json");
        Path outside = Files.createTempFile("outside", ".groovy");
        Files.writeString(outside, "dataset(\"evil\") { rows 1 }\n", StandardCharsets.UTF_8);

        // 只把 script 字段换成工作区之外的路径；用正斜杠避免 Windows 反斜杠破坏 JSON
        String original = Files.readString(manifest, StandardCharsets.UTF_8);
        int colon = original.indexOf(':', original.indexOf("\"script\""));
        int quote = original.indexOf('"', colon) + 1;
        int end = original.indexOf('"', quote);
        String patched = original.substring(0, quote)
                + outside.toString().replace('\\', '/')
                + original.substring(end);
        Files.writeString(manifest, patched, StandardCharsets.UTF_8);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> new Replayer(generators(), sinks())
                        .replay(result.batchDir(), dir.resolve("evil-out"), dir));
        assertTrue(ex.getMessage().contains("越出工作区"), ex.getMessage());
        assertTrue(Files.notExists(dir.resolve("evil-out")),
                "被拦下时不应产出任何复现结果");
    }

    /**
     * 复现必须用得上第三方插件，否则用了插件的批次永远复现不出来。
     *
     * <p>实测：第三方 sink 全链（plugin new → 编译 → 装载 → run）跑通，verify 通过，
     * replay 却必然失败——它此前直接用 {@code DefaultPlugins}，只装内置插件，
     * 于是报「未注册的输出端类型：jsonl」。已改为按工作区加载插件。
     *
     * <p>这里用一个只注册进 registry 的 sink 模拟「第三方插件」，
     * 断言 replay 能用上它并逐字节复现。
     */
    @Test
    void replayUsesNonBuiltinSinkFromRegistry(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("plugin.groovy");
        Files.writeString(scriptFile, """
                dataset("t") {
                    rows 3
                    field "a", type: "seq", prefix: "C", width: 4
                    output "o", sink: "thirdparty", path: "{entity}.txt"
                }
                """, StandardCharsets.UTF_8);

        SinkRegistry withPlugin = sinks();
        withPlugin.register("thirdparty", LineSink::new);
        ScriptDef def = new ScriptLoader().load(scriptFile);
        RunResult result = new RunService(generators(), withPlugin).run(def,
                new RunOptions(Map.of(), 4242L, dir.resolve("out"), null, NOW, scriptFile.toString()));
        assertTrue(result.files().stream().anyMatch(f -> f.getFileName().toString().equals("t.txt")),
                "第三方 sink 应真的落盘：" + result.files());

        Replayer.Report report = new Replayer(generators(), withPlugin)
                .replay(result.batchDir(), dir.resolve("replay"), dir);
        assertTrue(report.ok(), "用了第三方插件的批次也应能复现：" + report.notes());
    }

    /** 越界提示必须告诉用户「该传哪个 -w」，而不只是说越界。 */
    @Test
    void replayBoundaryMessageTellsUserWhatToPass(@TempDir Path dir) throws Exception {
        RunResult result = runOnce(dir);
        Path elsewhere = Files.createDirectories(dir.resolve("elsewhere"));
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> new Replayer(generators(), sinks())
                        .replay(result.batchDir(), elsewhere, elsewhere));
        String msg = ex.getMessage();
        assertTrue(msg.contains("越出工作区"), msg);
        // 这是用户唯一的出路，必须直接给出来值，而不是让人去猜
        assertTrue(msg.contains("-w"), "提示应给出 -w 参数：" + msg);
        assertTrue(msg.contains(dir.toString()) || msg.contains("t.groovy"),
                "提示应带上脚本所在目录：" + msg);
    }

    /**
     * **两边都是 0 个文件时，必须说清「复现一致」是空的。**
     *
     * <p>纯数据库输出端就是这样：jdbc 不落文件，{@code artifacts()} 返回空，
     * manifest 的 {@code files} 是 {@code []}，于是 expected/actual 两个空列表
     * 天然"相等"——{@code replay} 报「复现一致」退出码 0，而**没有任何东西被比对过**。
     * 数据确实被重新插入，但没有任何环节核对过它。
     *
     * <p>刻意**不断言 ok() 为 false**：批次本身没错（数据真的又插了一遍），
     * 不该让 CI 红。要的是"别把一个空比对说成已验证"。
     */
    @Test
    void replayDisclosesWhenNothingWasCompared(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("t.groovy");
        // 用一个 artifacts() 为空的 sink 模拟 jdbc：产物清单里就不会有文件
        SinkRegistry registry = sinks();
        registry.register("nothing", () -> new com.bb_docs.hermitix.seed.spi.Sink() {
            @Override
            public String type() {
                return "nothing";
            }

            @Override
            public void open(com.bb_docs.hermitix.seed.spi.SinkContext ctx) {
            }

            @Override
            public void write(com.bb_docs.hermitix.seed.spi.RowData row) {
            }

            @Override
            public void close() {
            }
        });
        Files.writeString(scriptFile, """
                dataset("t") {
                    rows 3
                    field "a", type: "seq", prefix: "C", width: 4
                    output "o", sink: "nothing", path: "{entity}.out"
                }
                """, StandardCharsets.UTF_8);
        ScriptDef def = new ScriptLoader().load(scriptFile);
        RunResult result = new RunService(generators(), registry)
                .run(def, new RunOptions(Map.of(), 1L, dir.resolve("out"), null, NOW,
                        scriptFile.toString()));
        assertTrue(result.files().isEmpty(), "本用例要的是 0 个产物的批次，实际 " + result.files());

        Replayer.Report report = new Replayer(generators(), registry)
                .replay(result.batchDir(), dir.resolve("replay"), dir);
        assertTrue(report.notes().stream().anyMatch(
                        n -> n.contains("没有可复现比对的产物") || n.contains("未被逐条核对")),
                "空比对必须说出来：" + report.notes());
    }

    /**
     * 清单里的 {@code name} 被改掉时，复现必须把名字差异**说出来**。
     *
     * <p>实测（2026-11-11）：把 manifest 的某个条目 name 从 {@code t.csv} 改成别处
     * （sha256 未动），replay 报「复现一致」退出码 0——而 {@code verify} 对同一份
     * 改动报两条不通过。同一个篡改，一个工具看见、另一个看不见。
     *
     * <p>这里刻意**不断言 ok() 为 false**：名字差异不必然代表有问题（见
     * {@link Replayer#nameMismatchNotes} 的说明：{@code {date}} 等占位符取决于
     * 当时时刻，而清单没记时刻，跨天复现天生可能不同名）。要的是"别闷着不说"。
     */
    @Test
    void replayReportsRenamedManifestEntryInsteadOfSilence(@TempDir Path dir) throws Exception {
        RunResult result = runOnce(dir);
        Path manifest = result.batchDir().resolve("manifest.json");
        String original = Files.readString(manifest, StandardCharsets.UTF_8);
        // 只改成别的名字，sha256 保持原值
        Files.writeString(manifest, original.replace("\"name\": \"t.csv\"",
                "\"name\": \"别处.csv\""), StandardCharsets.UTF_8);

        Replayer.Report report = new Replayer(generators(), sinks())
                .replay(result.batchDir(), dir.resolve("replay"), dir);
        assertTrue(report.notes().stream().anyMatch(n -> n.contains("文件名校对不一致")),
                "名字被改过必须说出来：" + report.notes());
        // 两边名字都要给，否则"不一致"这句话没有可操作性
        assertTrue(report.notes().stream()
                        .anyMatch(n -> n.contains("别处.csv") && n.contains("t.csv")),
                () -> "提示应同时列出清单与复现的名字：" + report.notes());
    }

    /** 名字对得上时一个字都不加——否则每次复现都带一句废话。 */
    @Test
    void replayIsSilentWhenNamesAgree(@TempDir Path dir) throws Exception {
        RunResult result = runOnce(dir);
        Replayer.Report report = new Replayer(generators(), sinks())
                .replay(result.batchDir(), dir.resolve("replay"), dir);
        assertTrue(report.notes().stream().noneMatch(n -> n.contains("文件名校对不一致")),
                () -> "无差异时不应提名字：" + report.notes());
    }

    /** 只写一行的极简 sink，用来模拟「非内置」输出端。 */
    static final class LineSink implements com.bb_docs.hermitix.seed.spi.Sink {

        private java.io.BufferedWriter writer;
        private Path target;

        @Override
        public String type() {
            return "thirdparty";
        }

        @Override
        public void open(com.bb_docs.hermitix.seed.spi.SinkContext ctx) {
            target = ctx.target();
            try {
                writer = Files.newBufferedWriter(target, ctx.encoding());
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        @Override
        public void write(com.bb_docs.hermitix.seed.spi.RowData row) {
            try {
                writer.write(row.values().stream()
                        .map(nv -> String.valueOf(nv.value().asText()))
                        .reduce((a, b) -> a + b).orElse(""));
                writer.newLine();
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        @Override
        public void close() {
            try {
                if (writer != null) {
                    writer.close();
                }
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        @Override
        public java.util.List<Path> artifacts() {
            return target == null ? java.util.List.of() : java.util.List.of(target);
        }
    }
}
