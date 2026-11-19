package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Excel 模板填充（docs/31 #18、docs/32 MDU-14）：占位符被真实字段值替换、
 * 每行一份 / append 一份、缺字段报错点名、数字字面量转数值单元格。
 */
class ExcelTemplateSinkTest {

    /** 造一个带 {{占位符}} 的模板工作簿。 */
    private static void makeTemplate(Path dir) throws Exception {
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("Sheet1");
            Row head = sheet.createRow(0);
            head.createCell(0).setCellValue("姓名");
            head.createCell(1).setCellValue("金额");
            Row template = sheet.createRow(1);
            template.createCell(0).setCellValue("{{姓名}}");
            template.createCell(1).setCellValue("{{金额}}");
            try (var out = Files.newOutputStream(dir.resolve("模板.xlsx"))) {
                wb.write(out);
            }
        }
    }

    /** 在产出根（含批次子目录）里按文件名找产物；找不到返回 null。 */
    private static Path find(Path root, String name) throws Exception {
        try (var walk = Files.walk(root)) {
            return walk.filter(p -> p.getFileName().toString().equals(name))
                    .findFirst().orElse(null);
        }
    }

    private static Path run(Path dir, String scriptBody) throws Exception {
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, scriptBody, StandardCharsets.UTF_8);
        WorkspaceConfig config = WorkspaceConfig.load(dir);
        ScriptDef def = config.apply(new ScriptLoader().load(script));
        new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(Map.of(), 1L, dir.resolve("out"), null,
                        LocalDateTime.now(), script.toString(), null,
                        config.defaultEncoding()));
        return dir.resolve("out");
    }

    /** perRow 模式：每行一份 xlsx，占位符被替换为真实字段值。 */
    @Test
    void perRowFillsTemplateWithValues(@TempDir Path dir) throws Exception {
        makeTemplate(dir);
        var out = run(dir, """
                dataset("合同") {
                    rows 1
                    field "姓名", type: "const", value: "张三"
                    field "金额", type: "const", value: "123.45"
                    output "x", sink: "excel-template", template: "模板.xlsx",
                        path: "合同_{值:姓名}.xlsx"
                }
                """);

        Path produced = find(out, "合同_张三.xlsx");
        assertTrue(produced != null, "应产出每行一份 xlsx：" + out);
        try (Workbook wb = new XSSFWorkbook(Files.newInputStream(produced))) {
            Sheet sheet = wb.getSheetAt(0);
            Row data = sheet.getRow(1);
            assertEquals("张三", data.getCell(0).getStringCellValue());
            // 数字字面量转数值单元格（Excel 里可参与合计）——这是 {"123.45"} 的设计行为
            assertEquals(123.45, data.getCell(1).getNumericCellValue(), 0.0001);
        }
    }

    /** append 模式：多行共用一份工作簿（末行被填充）。 */
    @Test
    void appendModeFillsSameWorkbook(@TempDir Path dir) throws Exception {
        makeTemplate(dir);
        var out = run(dir, """
                dataset("合同") {
                    rows 2
                    field "姓名", type: "const", value: "李四"
                    field "金额", type: "const", value: "88.00"
                    output "x", sink: "excel-template", template: "模板.xlsx",
                        mode: "append", path: "汇总.xlsx"
                }
                """);

        Path produced = find(out, "汇总.xlsx");
        assertTrue(produced != null, "append 应只产出一份：" + out);
        try (Workbook wb = new XSSFWorkbook(Files.newInputStream(produced))) {
            // POI 的 Sheet 实现 Iterable<Row>；用迭代器取末行（非 Collection）
            Row last = null;
            for (Row r : wb.getSheetAt(0)) {
                last = r;
            }
            assertNotNull(last, "append 模式应至少有一行");
            assertEquals("李四", last.getCell(0).getStringCellValue());
        }
    }

    /** 占位符引用了本行没有的字段：报错点名。 */
    @Test
    void unknownPlaceholderFailsLoudly(@TempDir Path dir) throws Exception {
        makeTemplate(dir);
        RuntimeException e = assertThrows(RuntimeException.class, () -> run(dir, """
                dataset("合同") {
                    rows 1
                    field "姓名", type: "const", value: "张三"
                    output "x", sink: "excel-template", template: "模板.xlsx"
                }
                """));
        assertTrue(String.valueOf(e.getMessage()).contains("{{金额}}"),
                "报错要点名缺失字段：" + e.getMessage());
    }
}
