package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分隔文件（CSV/TSV）的列形态比对（docs/26 §14 选项 A）：反推 CSV 初稿后，
 * 能验证「造出来的像不像原始数据」——此前这一步只有定长能走（能力缺口）。
 *
 * <p>验收：① 形态一致即通过（值可不同）② 形态不同则逐列点名 ③ 表头行不参与
 * 比对 ④ 列数不同要报出来 ⑤ 引号内换行的多行单元格按**一条记录**处理。
 */
class DelimitedDiffServiceTest {

    private static final String SCRIPT = """
            dataset("客户") {
                rows 5
                field "custNo", type: "seq", prefix: "C", width: 4
                field "name", type: "name"
                field "amount", type: "decimal", min: "10.00", max: "99.99", scale: 2
                output "表", sink: "csv", path: "客户.csv"
            }
            """;

    private static ScriptDef def(Path script) throws Exception {
        return new ScriptLoader().load(script);
    }

    private static Path script(Path dir) throws Exception {
        Path file = dir.resolve("c.groovy");
        Files.writeString(file, SCRIPT, StandardCharsets.UTF_8);
        return file;
    }

    private static RunOptions options(Path script) {
        return new RunOptions(Map.of(), 1L, Path.of("."), null, LocalDateTime.now(),
                script.toString(), null, StandardCharsets.UTF_8);
    }

    /** 形态一致（值可不同）→ 通过。 */
    @Test
    void sameShapePasses(@TempDir Path dir) throws Exception {
        Path script = script(dir);
        Path sample = dir.resolve("sample.csv");
        Files.writeString(sample, """
                C0001,张三,10.00
                C0002,李四,99.99
                C0003,王五,50.00
                """, StandardCharsets.UTF_8);

        ScriptDef def = def(script);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);

        DelimitedDiffService.Report report = new DelimitedDiffService(
                com.bb_docs.hermitix.seed.service.DefaultPlugins.generators())
                .diff(sample, def, entity, output, 5, options(script));

        assertTrue(report.ok(), "形态一致应通过：" + report.lines());
        assertEquals(3, report.compared(), "应比对 3 行数据");
        assertEquals(',', report.delimiter());
        assertFalse(report.hasHeader(), "首行是数据行，应识别为无表头");
    }

    /** 形态不同（数字列 vs 文本列）→ 逐列点名。 */
    @Test
    void differentShapeFailsPerColumn(@TempDir Path dir) throws Exception {
        Path script = script(dir);
        Path sample = dir.resolve("sample.csv");
        // 第二列是纯数字，与脚本的姓名列（文本）形态不符
        Files.writeString(sample, """
                C0001,12345,10.00
                C0002,67890,99.99
                """, StandardCharsets.UTF_8);

        ScriptDef def = def(script);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);

        DelimitedDiffService.Report report = new DelimitedDiffService(
                com.bb_docs.hermitix.seed.service.DefaultPlugins.generators())
                .diff(sample, def, entity, output, 5, options(script));

        assertFalse(report.ok(), "形态不符应不通过");
        assertTrue(report.lines().get(0).problems().stream()
                        .anyMatch(p -> p.contains("第 2 列")),
                "应点名第 2 列：" + report.lines().get(0).problems());
    }

    /** 表头行不参与比对（表头是列名，不是数据行）。 */
    @Test
    void headerRowIsNotCompared(@TempDir Path dir) throws Exception {
        Path script = script(dir);
        Path sample = dir.resolve("sample.csv");
        Files.writeString(sample, """
                客户号,姓名,金额
                C0001,张三,10.00
                C0002,李四,99.99
                """, StandardCharsets.UTF_8);

        ScriptDef def = def(script);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);

        DelimitedDiffService.Report report = new DelimitedDiffService(
                com.bb_docs.hermitix.seed.service.DefaultPlugins.generators())
                .diff(sample, def, entity, output, 5, options(script));

        assertTrue(report.hasHeader(), "首行全非数字且数据行有数字 → 应识别为表头");
        assertEquals(2, report.compared(), "表头不参与比对，只比 2 行数据");
        assertTrue(report.ok(), report.lines().toString());
    }

    /** 列数不同 → 报列数不同（不是逐列错位报一串）。 */
    @Test
    void columnCountMismatchReported(@TempDir Path dir) throws Exception {
        Path script = script(dir);
        Path sample = dir.resolve("sample.csv");
        Files.writeString(sample, """
                C0001,张三,10.00,多余列
                C0002,李四,99.99,多余列
                """, StandardCharsets.UTF_8);

        ScriptDef def = def(script);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);

        DelimitedDiffService.Report report = new DelimitedDiffService(
                com.bb_docs.hermitix.seed.service.DefaultPlugins.generators())
                .diff(sample, def, entity, output, 5, options(script));

        assertFalse(report.ok());
        assertTrue(report.lines().get(0).problems().get(0).contains("列数不同"),
                report.lines().get(0).problems().toString());
    }

    /** 引号内含分隔符与换行的单元格：按**一条记录**处理（RFC 4180）。 */
    @Test
    void quotedMultilineCellCountsAsOneRecord(@TempDir Path dir) throws Exception {
        Path script = script(dir);
        Path sample = dir.resolve("sample.csv");
        // 第二列含逗号与换行（引号内）——物理行数 3，逻辑记录数 2
        Files.writeString(sample, """
                C0001,"张三,备注
                第二行",10.00
                C0002,李四,99.99
                """, StandardCharsets.UTF_8);

        ScriptDef def = def(script);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);

        DelimitedDiffService.Report report = new DelimitedDiffService(
                com.bb_docs.hermitix.seed.service.DefaultPlugins.generators())
                .diff(sample, def, entity, output, 5, options(script));

        assertEquals(2, report.compared(), "引号内换行应算一条记录，逻辑记录 2 条");
        assertTrue(report.ok(), report.lines().toString());
    }

    /** TSV：脚本输出端也配 tab 时可比（分隔符以**脚本**为准，见实现注释）。 */
    @Test
    void tabSeparatedAlsoWorks(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("c.groovy");
        Files.writeString(scriptFile, """
                dataset("客户") {
                    rows 5
                    field "custNo", type: "seq", prefix: "C", width: 4
                    field "name", type: "name"
                    field "amount", type: "decimal", min: "10.00", max: "99.99", scale: 2
                    output "表", sink: "csv", path: "客户.tsv", delimiter: "\\t"
                }
                """, StandardCharsets.UTF_8);
        Path sample = dir.resolve("sample.tsv");
        Files.writeString(sample, """
                C0001\t张三\t10.00
                C0002\t李四\t99.99
                """, StandardCharsets.UTF_8);

        ScriptDef def = def(scriptFile);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);

        DelimitedDiffService.Report report = new DelimitedDiffService(
                com.bb_docs.hermitix.seed.service.DefaultPlugins.generators())
                .diff(sample, def, entity, output, 5, options(scriptFile));

        assertEquals('\t', report.delimiter());
        assertTrue(report.ok(), report.lines().toString());
    }

    /**
     * 值里含分隔符时，**不能**把预演文本再拆一遍——真实产物是 {@code C0001,"100,00"}。
     *
     * <p>修前：预演渲染**未转义**（{@code C0001,100,00}），再按分隔符拆就多切出一列，
     * 于是把**本来就对**的产物判成「列数不同：样例 2 列，预演 3 列」
     * （2026-11-14 实测，见 docs/28 §54）。
     */
    @Test
    void valueContainingDelimiterIsNotSplitIntoExtraColumn(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("c.groovy");
        Files.writeString(scriptFile, """
                dataset("客户") {
                    rows 2
                    field "custNo", type: "const", value: "C0001"
                    field "amount", type: "const", value: "100,00"
                    output "表", sink: "csv", path: "客户.csv"
                }
                """, StandardCharsets.UTF_8);
        Path sample = dir.resolve("sample.csv");
        Files.writeString(sample, """
                C0001,"100,00"
                C0002,"200,00"
                """, StandardCharsets.UTF_8);

        ScriptDef def = def(scriptFile);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);

        DelimitedDiffService.Report report = new DelimitedDiffService(
                com.bb_docs.hermitix.seed.service.DefaultPlugins.generators())
                .diff(sample, def, entity, output, 5, options(scriptFile));

        assertEquals(2, report.compared(), "应比对 2 行数据");
        assertTrue(report.ok(), "值含分隔符不应被判成多一列：" + report.lines());
    }

    /**
     * 脚本输出带表头（csv 的 {@code header: true}）而样例不带：产物首行是字段名，
     * 与样例形态不同——要说出来，但**不判失败**。
     *
     * <p>不判失败的理由：样例侧的首行判别是启发式的（可能把数据行误认成表头），
     * 拿一个可能误判的信号去否掉一次本来正确的比对，是更糟的错。
     */
    @Test
    void headerOptionDifferenceIsSurfacedAsNote(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("c.groovy");
        Files.writeString(scriptFile, """
                dataset("客户") {
                    rows 2
                    field "custNo", type: "const", value: "C0001"
                    field "amount", type: "const", value: "100.00"
                    output "表", sink: "csv", path: "客户.csv", header: true
                }
                """, StandardCharsets.UTF_8);
        Path sample = dir.resolve("sample.csv");
        Files.writeString(sample, """
                C0001,100.00
                C0002,99.50
                """, StandardCharsets.UTF_8);

        ScriptDef def = def(scriptFile);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);

        DelimitedDiffService.Report report = new DelimitedDiffService(
                com.bb_docs.hermitix.seed.service.DefaultPlugins.generators())
                .diff(sample, def, entity, output, 5, options(scriptFile));

        assertTrue(report.outputHasHeader(), "脚本输出端确实写了表头");
        assertFalse(report.hasHeader(), "样例没有表头");
        assertTrue(report.notes().stream().anyMatch(n -> n.contains("表头")),
                "应提示表头不一致：" + report.notes());
        assertTrue(report.ok(), "数据行形态一致，不该因此判失败：" + report.lines());
    }

    /** 样例与脚本的分隔符不一致：明确报错（而不是报一串「列数不同」让人猜）。 */
    @Test
    void delimiterMismatchFailsLoudly(@TempDir Path dir) throws Exception {
        Path script = script(dir);       // 脚本 csv 输出默认逗号
        Path sample = dir.resolve("sample.tsv");
        Files.writeString(sample, """
                C0001\t张三\t10.00
                C0002\t李四\t99.99
                """, StandardCharsets.UTF_8);

        ScriptDef def = def(script);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);

        IllegalArgumentException e = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> new DelimitedDiffService(
                        com.bb_docs.hermitix.seed.service.DefaultPlugins.generators())
                        .diff(sample, def, entity, output, 5, options(script)));
        assertTrue(e.getMessage().contains("分隔符"), e.getMessage());
    }
}
