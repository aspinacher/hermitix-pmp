package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.plugin.builtin.DecimalGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.RefGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.CsvSink;
import com.bb_docs.hermitix.seed.plugin.builtin.FixedFileSink;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 端到端：Groovy 脚本 → 批次目录 + 清单 → 定长文件。 */
class ScriptRunEndToEndTest {

    private static final String SCRIPT = """
            dataset("客户") {
                rows 1000
                field "custNo", type: "seq", prefix: "C", width: 6
            }
            dataset("对账") {
                rows 3
                field "orderNo", type: "seq", prefix: "OD", width: 6
                field "custId",  type: "ref", from: "客户", field: "custNo", by: "mod(1000)"
                output "对账文件", sink: "fixed-file", path: "{entity}_{param:机构号}.txt",
                    encoding: "GBK", lineSep: "LF",
                    columns: [
                        [field: "orderNo", at: 0, len: 8],
                        [field: "custId",  at: 8, len: 7]
                    ]
            }
            """;

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 8, 14, 30, 5);

    private static GeneratorRegistry generators() {
        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(new SeqGenerator());
        registry.register(new RefGenerator());
        registry.register(new DecimalGenerator());
        return registry;
    }

    private static SinkRegistry sinks() {
        SinkRegistry registry = new SinkRegistry();
        registry.register("fixed-file", FixedFileSink::new);
        registry.register("csv", CsvSink::new);
        return registry;
    }

    private static RunResult run(Path dir, Path scriptFile, Map<String, String> params) {
        ScriptDef def = new ScriptLoader().load(scriptFile);
        return new RunService(generators(), sinks())
                .run(def, new RunOptions(params, 20261108L, dir.resolve("out"), null, NOW));
    }

    @Test
    void runsScriptIntoBatchDirWithManifest(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("对账.groovy");
        Files.writeString(scriptFile, SCRIPT, StandardCharsets.UTF_8);

        RunResult result = run(dir, scriptFile, Map.of("机构号", "0012"));

        // 批次目录名由默认模板生成，时间来自冻结的 NOW
        assertEquals("20261108_143005_B20261108143005", result.batchDir().getFileName().toString());
        assertEquals(1, result.files().size(), "只有「对账」有输出端");

        Path file = result.batchDir().resolve("对账_0012.txt");
        assertTrue(Files.exists(file), "命名模板应已展开 {entity} 与 {param:机构号}");

        List<String> lines = Files.readAllLines(file, Charset.forName("GBK"));
        assertEquals("OD000001C000001", lines.get(0));
        assertEquals("OD000003C000003", lines.get(2));

        // 清单
        assertTrue(Files.exists(result.manifest()));
        String manifest = Files.readString(result.manifest(), StandardCharsets.UTF_8);
        assertTrue(manifest.contains("\"batch\": \"B20261108143005\""), manifest);
        assertTrue(manifest.contains("对账_0012.txt"), manifest);
        assertTrue(manifest.contains("\"sha256\":"), manifest);
    }

    @Test
    void rejectsOutputPathEscapingBatchDir(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("越界.groovy");
        Files.writeString(scriptFile, """
                dataset("x") {
                    rows 1
                    field "a", type: "seq", width: 1
                    output "o", sink: "csv", path: "../越界.csv"
                }
                """, StandardCharsets.UTF_8);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,                () -> run(dir, scriptFile, Map.of()));
        assertTrue(ex.getMessage().contains("越出批次目录"), ex.getMessage());
    }

    @Test
    void writesHeaderAndTrailerFromScript(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("表头.groovy");
        Files.writeString(scriptFile, """
                dataset("对账") {
                    rows 2
                    field "amt", type: "decimal", min: 1, max: 2, scale: 2
                    output "f", sink: "fixed-file", path: "f.txt", encoding: "UTF-8", lineSep: "LF",
                        columns: [ [field: "amt", at: 0, len: 15, align: "right", pad: "0", impliedScale: 2] ],
                        header: [ code: "H", columns: [ [value: "const:表头", at: 1, len: 6] ] ],
                        trailer: [ code: "T", columns: [
                            [value: "count", at: 1, len: 4, align: "right", pad: "0"],
                            [value: "sum:amt", at: 5, len: 10, align: "right", pad: "0", impliedScale: 2]
                        ] ]
                }
                """, StandardCharsets.UTF_8);

        RunResult result = run(dir, scriptFile, Map.of());
        List<String> lines = Files.readAllLines(result.batchDir().resolve("f.txt"), StandardCharsets.UTF_8);

        assertEquals(4, lines.size(), "头行 + 2 明细 + 尾行");
        // 头/尾行必须补齐到**正文行宽**，否则同一文件里出现多种行宽、下游按偏移解析会错位
        // 一律按**字节**宽度断言（定长文件的「宽」是字节，不是字符）
        assertEquals(15, lines.get(0).getBytes(StandardCharsets.UTF_8).length,
                "头行应补齐到正文行宽 15 字节（UTF-8 下「表头」占 9 字节，故字符数只有 11）");
        assertEquals("H表头", lines.get(0).strip());
        assertTrue(lines.get(3).startsWith("T0002"), "尾行应回填笔数：" + lines.get(3));
        assertEquals(15, lines.get(3).getBytes(StandardCharsets.UTF_8).length,
                "尾行也应是 15 字节，而不是自己那 15 字符 21 字节");
    }

    @Test
    void splitsOutputByMaxRows(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("分卷.groovy");
        Files.writeString(scriptFile, """
                dataset("对账") {
                    rows 5
                    field "orderNo", type: "seq", prefix: "OD", width: 6
                    output "f", sink: "fixed-file", path: "对账_{seq:2}.txt",
                        encoding: "UTF-8", lineSep: "LF",
                        split: [maxRows: 2],
                        columns: [ [field: "orderNo", at: 0, len: 8] ],
                        trailer: [ code: "T", columns: [
                            [value: "count", at: 1, len: 4, align: "right", pad: "0"]
                        ] ]
                }
                """, StandardCharsets.UTF_8);

        RunResult result = run(dir, scriptFile, Map.of());
        assertEquals(3, result.files().size(), "5 行按每卷 2 行应分 3 卷");

        List<String> first = Files.readAllLines(result.batchDir().resolve("对账_01.txt"),
                StandardCharsets.UTF_8);
        List<String> last = Files.readAllLines(result.batchDir().resolve("对账_03.txt"),
                StandardCharsets.UTF_8);
        assertEquals(3, first.size(), "卷1：2 明细 + 1 汇总行");
        assertEquals("OD000001", first.get(0));
        assertEquals("OD000002", first.get(1));
        assertEquals("T0002", first.get(2).strip(), "卷1 汇总应为 2 笔");
        assertEquals(8, first.get(2).length(), "汇总行应补齐到正文 8 字节宽");
        assertEquals(2, last.size(), "卷3：1 明细 + 1 汇总行");
        assertEquals("OD000005", last.get(0));
        assertEquals("T0001", last.get(1).strip(), "卷3 汇总应为 1 笔");
        assertEquals(8, last.get(1).length(), "汇总行应补齐到正文 8 字节宽");
    }

    /**
     * 数据驱动的越界：路径里的 {@code {param}} / {@code {值}} 是**外部数据**，
     * 不是脚本作者写的字面量——这条攻击面与上面那条（字面量 {@code ../}）不同，
     * 必须单独钉住。
     *
     * <p>实测（2026-11-10）：{@code {param:who}=../PWNED}、反斜杠形式、绝对路径
     * 都被 {@code RunService.resolveTarget} 的 {@code startsWith(base)} 拦下，
     * 报「输出路径越出批次目录」。字典值走 {@code {值:字段}} 同理。
     */
    @Test
    void rejectsTraversalComingFromParamValue(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("带参.groovy");
        Files.writeString(scriptFile, """
                dataset("x") {
                    rows 1
                    field "a", type: "seq"
                    output "o", sink: "csv", path: "{param:who}.csv"
                }
                """, StandardCharsets.UTF_8);

        for (String evil : List.of("../越界", "..\\..\\越界", "C:/越界", "/etc/越界")) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> run(dir, scriptFile, Map.of("who", evil)),
                    "参数值 " + evil + " 应被拒");
            assertTrue(ex.getMessage().contains("越出批次目录"),
                    "报错应点明越界：" + ex.getMessage());
        }
    }

    /** 字典值经 {@code {值:字段}} 进文件名，同样要拦。 */
    @Test
    void rejectsTraversalComingFromDictValue(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("字典值.groovy");
        Files.writeString(scriptFile, """
                dict("毒药") {
                    from "inline"
                    values "../../越界"
                }
                dataset("x") {
                    rows 1
                    field "v", type: "dict", dict: "毒药"
                    output "o", sink: "csv", path: "{值:v}.csv"
                }
                """, StandardCharsets.UTF_8);

        // 用完整内置注册表：本文件的 generators() 助手只注册了三个生成器，
        // 没有 dict，会先在「未注册的字段生成器类型」上炸，压根测不到路径那一层。
        ScriptDef def = new ScriptLoader().load(scriptFile);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                        .run(def, new RunOptions(Map.of(), 20261108L, dir.resolve("out"),
                                null, NOW)));
        assertTrue(ex.getMessage().contains("越出批次目录"), ex.getMessage());
    }

    /**
     * 反证：普通参数值必须仍能当文件名用，别为了防越界把合法用法也拦了
     * （否则用户连「按机构号分文件」都做不到）。
     */
    @Test
    void plainParamValueStillUsableAsFileName(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("正常.groovy");
        Files.writeString(scriptFile, """
                dataset("x") {
                    rows 1
                    field "a", type: "seq"
                    output "o", sink: "csv", path: "{param:who}.csv"
                }
                """, StandardCharsets.UTF_8);

        RunResult result = run(dir, scriptFile, Map.of("who", "机构0012"));
        assertTrue(result.files().stream()
                        .anyMatch(f -> f.getFileName().toString().equals("机构0012.csv")),
                "普通参数值应能作为文件名：" + result.files());
    }
}
