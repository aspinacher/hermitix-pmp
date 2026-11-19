package com.bb_docs.hermitix.seed.service.exec;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.plugin.builtin.CsvSink;
import com.bb_docs.hermitix.seed.plugin.builtin.DecimalGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunResult;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Arrays;
import java.util.Set;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行器契约测试（见 docs/30）：**派发层换了，产物不能变**。
 *
 * <p>核心断言是「LocalExecutor 跑出来的与串行逐字节一致」——这是控制/执行拆缝的
 * 验收前提。若哪天 executor 的行为漂了，这里立刻红。
 */
class LocalExecutorTest {

    private static final String SCRIPT = """
            dataset("订单") {
                rows 6
                field "orderNo", type: "seq", prefix: "OD", width: 4
                field "amount", type: "decimal", min: 1, max: 99, scale: 2
                output "csv", sink: "csv", path: "{entity}.csv", header: true
            }
            """;

    private static final java.time.LocalDateTime NOW = LocalDateTime.of(2026, 11, 9, 10, 0, 0);

    private ScriptDef script(Path dir) throws Exception {
        Path file = dir.resolve("t.groovy");
        Files.writeString(file, SCRIPT, StandardCharsets.UTF_8);
        return WorkspaceConfig.load(dir).apply(new ScriptLoader().load(file));
    }

    /** 全区间一次跑 = 串行等价。 */
    @Test
    void executesWholeRangeAndProducesExactBytes(@TempDir Path dir) throws Exception {
        ScriptDef def = script(dir);
        OutputDef output = def.entities().get(0).outputs().get(0);
        Path target = dir.resolve("out").resolve("all.csv");

        GeneratorRegistry generators = new GeneratorRegistry();
        generators.register(new SeqGenerator());
        generators.register(new DecimalGenerator());
        SinkRegistry sinks = new SinkRegistry();
        sinks.register("csv", CsvSink::new);

        Task task = new Task(def, "订单", 0, 6, 42L, Map.of(), output, target);
        TaskResult result = new LocalExecutor(generators, sinks).execute(task);

        assertTrue(result.ok(), result.problems().toString());
        assertEquals(6, result.rows());
        assertNotNull(result.sha256(), "落了盘就必须自报 sha256");
        assertTrue(Files.isRegularFile(target));

        List<String> lines = Files.readAllLines(target, StandardCharsets.UTF_8);
        assertEquals(7, lines.size(), "表头 + 6 行");
        assertEquals("orderNo,amount", lines.get(0));
        assertTrue(lines.get(1).startsWith("OD0001,"), lines.get(1));
        assertTrue(lines.get(6).startsWith("OD0006,"), lines.get(6));
    }

    /**
     * 行号区间必须真的只落区间内的行——这是跨节点分派的地基。
     *
     * <p>执行器内部会求值整个实体（引用要按行号惰性取），但只有区间内的行能落盘。
     */
    @Test
    void rowRangeIsHonoredSoTasksCanPartitionWork(@TempDir Path dir) throws Exception {
        ScriptDef def = script(dir);
        OutputDef output = def.entities().get(0).outputs().get(0);

        GeneratorRegistry generators = new GeneratorRegistry();
        generators.register(new SeqGenerator());
        generators.register(new DecimalGenerator());
        SinkRegistry sinks = new SinkRegistry();
        sinks.register("csv", CsvSink::new);

        Path a = dir.resolve("part_a.csv");
        Path b = dir.resolve("part_b.csv");
        TaskResult r1 = new LocalExecutor(generators, sinks)
                .execute(new Task(def, "订单", 0, 3, 42L, Map.of(), output, a));
        TaskResult r2 = new LocalExecutor(generators, sinks)
                .execute(new Task(def, "订单", 3, 6, 42L, Map.of(), output, b));

        assertTrue(r1.ok() && r2.ok());
        assertEquals(3, r1.rows());
        assertEquals(3, r2.rows());
        assertEquals(List.of("OD0001", "OD0002", "OD0003"), orderNos(a));
        assertEquals(List.of("OD0004", "OD0005", "OD0006"), orderNos(b));
    }

    /** 分段跑的产物拼起来，必须与一次跑完逐字节一致（可分片性的实证）。 */
    @Test
    void partitionedRunsConcatenateToWholeRun(@TempDir Path dir) throws Exception {
        ScriptDef def = script(dir);
        OutputDef output = def.entities().get(0).outputs().get(0);

        GeneratorRegistry generators = new GeneratorRegistry();
        generators.register(new SeqGenerator());
        generators.register(new DecimalGenerator());
        SinkRegistry sinks = new SinkRegistry();
        sinks.register("csv", CsvSink::new);

        Path whole = dir.resolve("whole.csv");
        new LocalExecutor(generators, sinks)
                .execute(new Task(def, "订单", 0, 6, 42L, Map.of(), output, whole));

        StringBuilder pieces = new StringBuilder();
        for (int i = 0; i < 6; i += 2) {
            Path piece = dir.resolve("p" + i + ".csv");
            TaskResult r = new LocalExecutor(generators, sinks)
                    .execute(new Task(def, "订单", i, i + 2, 42L, Map.of(), output, piece));
            assertTrue(r.ok(), r.problems().toString());
            // 每段都带表头（各段是独立任务、各自开 sink），拼时去掉后段的表头
            List<String> lines = Files.readAllLines(piece, StandardCharsets.UTF_8);
            pieces.append(String.join("\n", lines.subList(1, lines.size()))).append('\n');
        }
        String wholeText = Files.readString(whole, StandardCharsets.UTF_8);
        String expected = wholeText.lines().skip(1).reduce((x, y) -> x + "\n" + y).orElse("") + "\n";
        assertEquals(expected, pieces.toString(), "分段拼接须与整段内容一致（顺序 + 取值）");
    }

    /**
     * 目标上什么都没落时：不算失败，也不自报 sha256（jdbc 等输出端的既有语义）。
     *
     * <p>用一个「什么都不写」的假 sink 验这条契约——真实 jdbc 还要建表，
     * 与这里要验的东西无关。
     */
    @Test
    void reportsNoArtifactWhenSinkWritesNoFile(@TempDir Path dir) throws Exception {
        ScriptDef def = script(dir);
        OutputDef output = new OutputDef("空写", "void", "订单.out", Map.of());
        Path target = dir.resolve("订单.out");

        GeneratorRegistry generators = new GeneratorRegistry();
        generators.register(new SeqGenerator());
        generators.register(new DecimalGenerator());
        SinkRegistry sinks = new SinkRegistry();
        sinks.register("void", VoidSink::new);

        TaskResult result = new LocalExecutor(generators, sinks)
                .execute(new Task(def, "订单", 0, 6, 42L, Map.of(), output, target));

        assertTrue(result.ok(), "没落盘不是失败：" + result.problems());
        assertNull(result.artifact(), "无产物时 artifact 必须为 null，控制节点才不入清单");
        assertNull(result.sha256(), "没有文件就没有 sha256");
        assertEquals(6, result.rows(), "行数仍要如实回报（调用方要据此对账）");
    }

    /** 什么都不写的输出端：模拟 jdbc 这类不往 target 落文件的 sink。 */
    private static final class VoidSink implements com.bb_docs.hermitix.seed.spi.Sink {

        @Override
        public String type() {
            return "void";
        }

        @Override
        public void open(com.bb_docs.hermitix.seed.spi.SinkContext ctx) {
            // 什么都不建
        }

        @Override
        public void write(com.bb_docs.hermitix.seed.spi.RowData row) {
            // 什么都不写
        }

        @Override
        public void close() {
        }
    }

    /** 失败要给病因，不能把异常原样抛出上层。 */
    @Test
    void failureIsReportedAsProblemsNotThrown(@TempDir Path dir) throws Exception {
        ScriptDef def = script(dir);
        OutputDef output = def.entities().get(0).outputs().get(0);
        GeneratorRegistry generators = new GeneratorRegistry();   // 空注册表 → 生成器全缺
        SinkRegistry sinks = new SinkRegistry();                  // ← sink 也空，先爆这个

        TaskResult result = new LocalExecutor(generators, sinks)
                .execute(new Task(def, "订单", 0, 6, 42L, Map.of(), output, dir.resolve("x.csv")));

        assertFalse(result.ok(), "缺生成器应判失败");
        assertTrue(result.problems().stream().anyMatch(p -> p.contains("csv")),
                "原因应点明缺的是哪个 SPI（此处 sink 先缺）：" + result.problems());
    }

    private static List<String> orderNos(Path csv) throws Exception {
        return Files.readAllLines(csv, StandardCharsets.UTF_8).stream()
                .skip(1)                     // 去掉表头
                .map(l -> l.split(",")[0])
                .toList();
    }

    /** 同一脚本经 RunService 默认路径跑出来的清单字段，验证 Test 自身可用。 */
    @Test
    void runServiceDefaultPathStillWorks(@TempDir Path dir) throws Exception {
        ScriptDef def = script(dir);
        RunResult result = new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(Map.of(), 42L, dir.resolve("out"), null, NOW,
                        dir.resolve("t.groovy").toString()));
        assertEquals(1, result.files().size());
        assertTrue(Files.isRegularFile(result.files().get(0)));
    }

    /**
     * 字典文件等相对路径必须以 {@code task.dictBase()} 为基准解析。
     *
     * <p>这是 Phase 1 重构引入的回归：RunService 原本用 workspaceOf(按脚本目录)
     * 解析字典，改成派发 Task 后这个基准没跟着走，LocalExecutor 用自己的 "."，
     * 于是带 {@code -w} 也用不了外部字典文件——报「无法读取字典文件：dicts.csv
     * （基于工作区 . 解析）」。
     *
     * <p>关键：**374 个测试全绿都没抓到它**，因为测试多用 inline 字典，
     * 不走外部文件路径。所以这条测试必须真的落一个外部字典文件。
     */
    @Test
    void resolvesExternalDictFileAgainstTaskDictBase(@TempDir Path dir) throws Exception {
        // 字典文件放在 ws 下，脚本在子目录里 —— dictBase 必须是 ws，不能是 "."
        Path ws = dir.resolve("ws");
        Files.createDirectories(ws.resolve("scripts"));
        Files.writeString(ws.resolve("dicts.csv"), String.join(System.lineSeparator(), "北京", "上海", "广州", ""), StandardCharsets.UTF_8);
        Path scriptFile = ws.resolve("scripts").resolve("d.groovy");
        Files.writeString(scriptFile, """
                dict("城市") {
                    from "file"
                    path "dicts.csv"
                }
                dataset("客户") {
                    rows 3
                    field "city", type: "dict", dict: "城市"
                }
                """, StandardCharsets.UTF_8);

        ScriptDef def = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(scriptFile);
        OutputDef output = new com.bb_docs.hermitix.seed.spi.model.OutputDef(
                "csv", "csv", "c.csv", java.util.Map.of());

        GeneratorRegistry generators = new GeneratorRegistry();
        generators.register(new com.bb_docs.hermitix.seed.plugin.builtin.DictGenerator());
        generators.register(new com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator());
        SinkRegistry sinks = new SinkRegistry();
        sinks.register("csv", com.bb_docs.hermitix.seed.plugin.builtin.CsvSink::new);

        // dictBase = ws（脚本所在目录的上级）
        Task task = new Task(def, "客户", 0, 3, 7L, java.util.Map.of(), output,
                ws.resolve("c.csv"), 1, ws, "UTF-8", null);
        TaskResult result = new LocalExecutor(generators, sinks).execute(task);
        assertTrue(result.ok(), "字典应能按 dictBase 解析：" + result.problems());

        String text = Files.readString(ws.resolve("c.csv"), StandardCharsets.UTF_8);
        // 用 lines() 逐行拆，避免在不同平台上写死行分隔符
        java.util.Set<String> cities = new java.util.LinkedHashSet<>(
                text.lines().filter(s -> !s.isBlank()).toList());
        assertEquals(java.util.Set.of("北京", "上海", "广州"), cities,
                "应取到字典里的全部取值，而不是报错或只出一种");

        // dictBase 缺失（null）时应退回 "."——老调用方行为不回退
        Task legacy = new Task(def, "客户", 0, 3, 7L, java.util.Map.of(), output,
                ws.resolve("c2.csv"));
        TaskResult legacyResult = new LocalExecutor(generators, sinks).execute(legacy);
        assertFalse(legacyResult.ok(), "dictBase 为 null 时字典解析不到属预期（老调用方需自带）");
    }

    /**
     * 字典文件按 {@code task.dictEncoding()} 解码，不能硬编码 UTF-8。
     *
     * <p>同一处缺陷的第二张脸：{@code encoding: GBK} 的工作区里，GBK 字典按 UTF-8 解
     * 直接抛 {@code MalformedInputException}，而报错只说「无法读取字典文件」。
     * 跨进程时这个名字还必须随任务过网——执行节点那份 {@code hermitix-seed.yaml}
     * 与控制节点的未必相同（见 docs/09 §2.3）。
     */
    @Test
    void decodesDictFileWithTaskDictEncoding(@TempDir Path dir) throws Exception {
        Path ws = dir.resolve("ws");
        Files.createDirectories(ws);
        // 真 GBK 字节：这三个城市名在 UTF-8 下是非法序列，编码错了必然炸
        Files.write(ws.resolve("cities.csv"), "北京,首都\n上海,沪\n广州,穗\n"
                .getBytes(java.nio.charset.Charset.forName("GBK")));
        Files.writeString(ws.resolve("d.groovy"), """
                dict("城市") {
                    from "file"
                    path "cities.csv"
                }
                dataset("客户") {
                    rows 3
                    field "城市", type: "dict", dict: "城市"
                }
                """, StandardCharsets.UTF_8);

        ScriptDef def = new com.bb_docs.hermitix.seed.script.ScriptLoader()
                .load(ws.resolve("d.groovy"));
        OutputDef output = new com.bb_docs.hermitix.seed.spi.model.OutputDef(
                "csv", "csv", "c.csv", java.util.Map.of("encoding", "GBK"));

        GeneratorRegistry generators = new GeneratorRegistry();
        generators.register(new com.bb_docs.hermitix.seed.plugin.builtin.DictGenerator());
        SinkRegistry sinks = new SinkRegistry();
        sinks.register("csv", com.bb_docs.hermitix.seed.plugin.builtin.CsvSink::new);

        Task gbk = new Task(def, "客户", 0, 3, 7L, java.util.Map.of(), output,
                ws.resolve("c.csv"), 1, ws, "GBK", null);
        TaskResult ok = new LocalExecutor(generators, sinks).execute(gbk);
        assertTrue(ok.ok(), "GBK 字典应能按 dictEncoding 解码：" + ok.problems());
        // 输出端也按 GBK 写，故整份产物按 GBK 解回来应是字典里的原值。
        // （输出端不指定 encoding 时会按 UTF-8 写，那时这里读出来才是乱码——
        //   那是输出端自己的约定，与字典解码无关。）
        assertEquals(List.of("北京", "上海", "广州"),
                Files.readAllLines(ws.resolve("c.csv"),
                        java.nio.charset.Charset.forName("GBK")).stream()
                        .filter(s -> !s.isBlank()).toList());

        // 反向：同样的文件按 UTF-8 交办必须失败——否则上一条可能是空转
        Task wrong = new Task(def, "客户", 0, 3, 7L, java.util.Map.of(), output,
                ws.resolve("c2.csv"), 1, ws, "UTF-8", null);
        TaskResult bad = new LocalExecutor(generators, sinks).execute(wrong);
        assertFalse(bad.ok(), "GBK 文件按 UTF-8 解码必须失败");
        assertTrue(bad.problems().stream().anyMatch(p -> p.contains("UTF-8")),
                "报错应点明按什么字符集解码：" + bad.problems());
    }

    /**
     * 相对 {@code dictBase} 必须被**拒绝**，而不是被"归一」。
     *
     * <p>{@link Task} 的契约写明它必须是绝对路径（会过网）。相对基准其实没法救：
     * {@code toAbsolutePath()} 也是拿**执行进程**的 CWD 去补，补出来的路径在
     * 另一台机器上依然是随机的。我第一版正是那么"归一"的，测试一挪 CWD 就露馅。
     */
    @Test
    void relativeDictBaseIsRejectedNotGuessed(@TempDir Path dir) throws Exception {
        Path ws = dir.resolve("ws");
        Files.createDirectories(ws);
        Files.writeString(ws.resolve("dicts.csv"), "北京\n上海\n", StandardCharsets.UTF_8);
        Path scriptFile = ws.resolve("d.groovy");
        Files.writeString(scriptFile, """
                dict("城市") {
                    from "file"
                    path "dicts.csv"
                }
                dataset("客户") {
                    rows 2
                    field "city", type: "dict", dict: "城市"
                    output "o", sink: "csv"
                }
                """, StandardCharsets.UTF_8);

        GeneratorRegistry generators = new GeneratorRegistry();
        generators.register(new com.bb_docs.hermitix.seed.plugin.builtin.DictGenerator());
        SinkRegistry sinks = new SinkRegistry();
        sinks.register("csv", com.bb_docs.hermitix.seed.plugin.builtin.CsvSink::new);
        ScriptDef def = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(scriptFile);

        Task task = new Task(def, "客户", 0, 2, 7L, java.util.Map.of(),
                def.entities().get(0).outputs().get(0),
                dir.resolve("ws").resolve("c.csv"), 1,
                java.nio.file.Path.of("ws"), "UTF-8", null);
        TaskResult result = new LocalExecutor(generators, sinks).execute(task);
        assertFalse(result.ok(), "相对 dictBase 必须被拒绝");
        assertTrue(result.problems().stream().anyMatch(p -> p.contains("绝对路径")),
                "报错应说明必须是绝对路径：" + result.problems());
    }

    /**
     * 控制节点自己也要守住契约——这是真凶的那一半。
     *
     * <p>{@code RunService.workspaceOf} 在 {@code scriptPath} 为空时曾返回
     * {@code "."}，正好会把上面那条拒绝触发。所以这里直接断言：那种情况下
     * 运行仍能成功（说明 dictBase 已经是绝对路径）。
     */
    @Test
    void controlNodeAlwaysSuppliesAbsoluteDictBase(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("d.groovy");
        Files.writeString(scriptFile, """
                dataset("d") {
                    rows 2
                    field "a", type: "seq"
                    output "o", sink: "csv"
                }
                """, StandardCharsets.UTF_8);
        ScriptDef def = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(scriptFile);

        RunResult result = new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(Map.of(), 7L, dir.resolve("out"), null,
                        LocalDateTime.of(2026, 11, 11, 9, 0, 0), null, null));

        assertEquals(1, result.files().size(), "scriptPath 为空的运行也应成功");
    }
}
