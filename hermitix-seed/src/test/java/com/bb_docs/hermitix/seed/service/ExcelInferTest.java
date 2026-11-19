package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.infer.ExcelInferrer;
import com.bb_docs.hermitix.seed.infer.TableColumn;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Excel 反推（按单元格类型，精度高于纯文本）。 */
class ExcelInferTest {

    private static Path writeWorkbook(Path dir) throws Exception {
        Path xlsx = dir.resolve("sample.xlsx");
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("客户");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("客户号");
            header.createCell(1).setCellValue("年龄");
            header.createCell(2).setCellValue("余额");
            header.createCell(3).setCellValue("开户日期");

            String[] ids = {"C0001", "C0002", "C0003"};
            int[] ages = {28, 35, 41};
            double[] balances = {1234.56, 99.0, 10000.0};
            CellStyle dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd"));

            for (int i = 0; i < ids.length; i++) {
                Row row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue(ids[i]);
                row.createCell(1).setCellValue(ages[i]);
                row.createCell(2).setCellValue(balances[i]);
                Cell dateCell = row.createCell(3);
                dateCell.setCellValue(LocalDate.of(2026, 1, i + 1));
                dateCell.setCellStyle(dateStyle);
            }
            try (var out = Files.newOutputStream(xlsx)) {
                workbook.write(out);
            }
        }
        return xlsx;
    }

    @Test
    void infersExcelColumnsByCellType(@TempDir Path dir) throws Exception {
        ExcelInferrer.Inference inference = ExcelInferrer.infer(writeWorkbook(dir));

        assertTrue(inference.hasHeader(), "首行应为表头");
        assertEquals(List.of("客户号", "年龄", "余额", "开户日期"),
                inference.columns().stream().map(TableColumn::name).toList());
        assertEquals("str", inference.columns().get(0).generator(), "客户号应为文本");
        assertEquals("int", inference.columns().get(1).generator(), "年龄应为整数");
        assertEquals("decimal", inference.columns().get(2).generator(), "余额应为小数");
        assertEquals("date", inference.columns().get(3).generator(), "开户日期应为日期（按单元格类型）");
    }

    @Test
    void excelDraftIsLoadable(@TempDir Path dir) throws Exception {
        ExcelInferrer.Inference inference = ExcelInferrer.infer(writeWorkbook(dir));
        Path draft = dir.resolve("draft.groovy");
        java.nio.file.Files.writeString(draft, com.bb_docs.hermitix.seed.infer.DraftScript.excel(inference.columns()),
                java.nio.charset.StandardCharsets.UTF_8);

        com.bb_docs.hermitix.seed.spi.model.ScriptDef def =
                new com.bb_docs.hermitix.seed.script.ScriptLoader().load(draft);
        assertEquals(4, def.entities().get(0).fields().size(), "草稿应可加载");
        assertEquals("excel", def.entities().get(0).outputs().get(0).sink(), "草稿应产出 Excel 输出端");
    }

    /**
     * 纯文本单元格也要能判出表头。
     *
     * <p>实测：全部用 {@code setCellValue(String)} 写入时（文本粘贴/导入 CSV 的常见形态），
     * 早先的「至少一列为数字单元格类型」永不成立，于是 {@code id,name,amt} 被判无表头、
     * 列名变成 文本/文本2/文本3。这与 DelimitedInferrer 修过的是同一个 bug，
     * 只是那里修完没同步到 Excel 这条路径。
     */
    @Test
    void detectsHeaderFromTextCells(@TempDir Path dir) throws Exception {
        Path xlsx = dir.resolve("text.xlsx");
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("S");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("custNo");
            header.createCell(1).setCellValue("name");
            header.createCell(2).setCellValue("amt");
            Row r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue("1");
            r1.createCell(1).setCellValue("tom");
            r1.createCell(2).setCellValue("9.5");
            Row r2 = sheet.createRow(2);
            r2.createCell(0).setCellValue("2");
            r2.createCell(1).setCellValue("amy");
            r2.createCell(2).setCellValue("12.25");
            try (var out = Files.newOutputStream(xlsx)) {
                workbook.write(out);
            }
        }

        ExcelInferrer.Inference inference = ExcelInferrer.infer(xlsx);
        assertTrue(inference.hasHeader(), "文本单元格也应能判出表头");
        assertEquals(List.of("custNo", "name", "amt"),
                inference.columns().stream().map(TableColumn::name).toList());
    }

    /** 只有 1 行必须报错，不能默默丢掉列名。 */
    @Test
    void singleRowWorkbookFailsInsteadOfLosingNames(@TempDir Path dir) throws Exception {
        Path xlsx = dir.resolve("one.xlsx");
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("S");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("a");
            header.createCell(1).setCellValue("b");
            header.createCell(2).setCellValue("c");
            try (var out = Files.newOutputStream(xlsx)) {
                workbook.write(out);
            }
        }

        IllegalArgumentException ex = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> ExcelInferrer.infer(xlsx));
        assertTrue(ex.getMessage().contains("1 行"), ex.getMessage());
    }
}
