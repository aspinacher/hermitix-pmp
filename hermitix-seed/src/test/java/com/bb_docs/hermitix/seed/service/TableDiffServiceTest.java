package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.infer.ExcelInferrer;
import com.bb_docs.hermitix.seed.infer.JsonInferrer;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 表格型样例（Excel / JSON）的**列形态比对**（docs/26 §14.5）。
 *
 * <p>此前 diff 只有定长与分隔两条路：反推 Excel/JSON 初稿后，用户想验证
 * 「造出来的像不像原始数据」无路可走（docs/26 §14 的能力缺口，这轮补上表格型那半）。
 *
 * <p>验收：① 形态一致即通过（值可不同）② 形态不同则逐列点名 ③ 表头行不参与比对
 * ④ 列数不同要报出来 ⑤ 两边表头不一致要提示。
 */
class TableDiffServiceTest {

    private static final String SCRIPT_EXCEL = """
            dataset("客户") {
                rows 5
                field "custNo", type: "seq", prefix: "C", width: 4
                field "age", type: "int", min: 18, max: 60
                output "表", sink: "excel", path: "客户.xlsx"
            }
            """;

    private static final String SCRIPT_JSON = """
            dataset("客户") {
                rows 5
                field "custNo", type: "seq", prefix: "C", width: 4
                field "age", type: "int", min: 18, max: 60
                output "报", sink: "json", path: "客户.json"
            }
            """;

    private static Path script(Path dir, String body) throws Exception {
        Path file = dir.resolve("c.groovy");
        Files.writeString(file, body, StandardCharsets.UTF_8);
        return file;
    }

    private static RunOptions options(Path script) {
        return new RunOptions(Map.of(), 1L, Path.of("."), null, LocalDateTime.now(),
                script.toString(), null, StandardCharsets.UTF_8);
    }

    /** 造一张 Excel（POI 写真实单元格类型）。 */
    private static Path writeExcel(Path dir, String name, List<String> header,
                                   List<List<Object>> rows) throws Exception {
        Path file = dir.resolve(name);
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Sheet1");
            Row head = sheet.createRow(0);
            for (int c = 0; c < header.size(); c++) {
                head.createCell(c).setCellValue(header.get(c));
            }
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                List<Object> values = rows.get(r);
                for (int c = 0; c < values.size(); c++) {
                    Object value = values.get(c);
                    if (value instanceof Number number) {
                        row.createCell(c).setCellValue(number.doubleValue());
                    } else {
                        row.createCell(c).setCellValue(String.valueOf(value));
                    }
                }
            }
            try (OutputStream out = Files.newOutputStream(file)) {
                workbook.write(out);
            }
        }
        return file;
    }

    private static TableDiffService.Report diffExcel(Path sample, Path script) throws Exception {
        ScriptDef def = new ScriptLoader().load(script);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);
        ExcelInferrer.SheetData sheet = ExcelInferrer.sheet(sample);
        return new TableDiffService(DefaultPlugins.generators())
                .diff(sheet.rows(), sheet.hasHeader(), def, entity, output, 5, options(script));
    }

    private static TableDiffService.Report diffJson(Path sample, Path script) throws Exception {
        ScriptDef def = new ScriptLoader().load(script);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);
        JsonInferrer.Table table = JsonInferrer.read(sample);
        return new TableDiffService(DefaultPlugins.generators())
                .diff(table.rows(), false, def, entity, output, 5, options(script));
    }

    /** Excel 样例形态一致 → 通过（表头行不参与比对）。 */
    @Test
    void excelSampleWithSameShapePasses(@TempDir Path dir) throws Exception {
        Path script = script(dir, SCRIPT_EXCEL);
        Path sample = writeExcel(dir, "sample.xlsx",
                List.of("custNo", "age"),
                List.of(List.of("C0001", 31), List.of("C0002", 42)));

        TableDiffService.Report report = diffExcel(sample, script);

        assertEquals(2, report.compared(), "表头不参与比对，只比 2 行数据");
        assertEquals(2, report.columns(), "样例 2 列");
        assertTrue(report.sampleHasHeader(), "首行是表头");
        assertTrue(report.ok(), report.lines().toString());
    }

    /** 形态不同（数字列 vs 文本列）→ 逐列点名。 */
    @Test
    void excelShapeMismatchIsReportedPerColumn(@TempDir Path dir) throws Exception {
        Path script = script(dir, SCRIPT_EXCEL);
        // 第二列是文本，与脚本的 int 列形态不符
        Path sample = writeExcel(dir, "sample.xlsx",
                List.of("custNo", "age"),
                List.of(List.of("C0001", "三十一"), List.of("C0002", "四十二")));

        TableDiffService.Report report = diffExcel(sample, script);

        assertFalse(report.ok(), "形态不符应不通过");
        assertTrue(report.lines().get(0).problems().stream()
                        .anyMatch(p -> p.contains("第 2 列")),
                "应点名第 2 列：" + report.lines().get(0).problems());
    }

    /** 列数不同 → 报列数不同（不是逐列错位报一串）。 */
    @Test
    void columnCountMismatchReported(@TempDir Path dir) throws Exception {
        Path script = script(dir, SCRIPT_EXCEL);
        Path sample = writeExcel(dir, "sample.xlsx",
                List.of("custNo", "age", "extra"),
                List.of(List.of("C0001", 31, "多出来的列")));

        TableDiffService.Report report = diffExcel(sample, script);

        assertFalse(report.ok());
        assertTrue(report.lines().get(0).problems().get(0).contains("列数不同"),
                report.lines().get(0).problems().toString());
    }

    /** JSON 样例：形态一致 → 通过。 */
    @Test
    void jsonSampleWithSameShapePasses(@TempDir Path dir) throws Exception {
        Path script = script(dir, SCRIPT_JSON);
        Path sample = dir.resolve("sample.json");
        Files.writeString(sample, """
                [{"custNo":"C0001","age":31},{"custNo":"C0002","age":42}]
                """, StandardCharsets.UTF_8);

        TableDiffService.Report report = diffJson(sample, script);

        assertEquals(2, report.compared());
        assertEquals(2, report.columns());
        assertFalse(report.sampleHasHeader(), "JSON 没有表头行");
        assertTrue(report.ok(), report.lines().toString());
    }

    /** JSON 样例形态不符 → 逐列点名。 */
    @Test
    void jsonShapeMismatchIsReportedPerColumn(@TempDir Path dir) throws Exception {
        Path script = script(dir, SCRIPT_JSON);
        Path sample = dir.resolve("sample.json");
        Files.writeString(sample, """
                [{"custNo":"C0001","age":"三十一"}]
                """, StandardCharsets.UTF_8);

        TableDiffService.Report report = diffJson(sample, script);

        assertFalse(report.ok());
        assertTrue(report.lines().get(0).problems().stream()
                        .anyMatch(p -> p.contains("第 2 列")),
                "应点名第 2 列：" + report.lines().get(0).problems());
    }

    /**
     * 两边表头不一致要说出来，但**不判失败**。
     *
     * <p>脚本的 excel 输出默认写表头，JSON 样例没有表头行——产物首行形态与样例不同。
     * 但样例侧的首行判别是启发式的，拿一个可能误判的信号去否掉一次正确的比对更糟。
     */
    @Test
    void headerDifferenceIsSurfacedAsNote(@TempDir Path dir) throws Exception {
        Path script = script(dir, SCRIPT_EXCEL);
        Path sample = dir.resolve("sample.json");
        Files.writeString(sample, """
                [{"custNo":"C0001","age":31}]
                """, StandardCharsets.UTF_8);

        ScriptDef def = new ScriptLoader().load(script);
        EntityDef entity = def.entities().get(0);
        OutputDef output = entity.outputs().get(0);
        JsonInferrer.Table table = JsonInferrer.read(sample);
        TableDiffService.Report report = new TableDiffService(DefaultPlugins.generators())
                .diff(table.rows(), false, def, entity, output, 5, options(script));

        assertTrue(report.outputHasHeader(), "excel 输出默认写表头");
        assertFalse(report.sampleHasHeader());
        assertTrue(report.notes().stream().anyMatch(n -> n.contains("表头")),
                "应提示表头不一致：" + report.notes());
        assertTrue(report.ok(), "数据行形态一致，不该因此判失败：" + report.lines());
    }
}
