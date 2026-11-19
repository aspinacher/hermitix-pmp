package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.infer.DbInferrer;
import com.bb_docs.hermitix.seed.infer.DraftScript;
import com.bb_docs.hermitix.seed.infer.ExcelInferrer;
import com.bb_docs.hermitix.seed.infer.JsonInferrer;
import com.bb_docs.hermitix.seed.infer.TableColumn;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Excel / JSON / DB 三类反推的**正确率评测**（docs/08 M2 承诺项的第三块）。
 *
 * <p>前两轮已补：定长（{@code InferAccuracyTest}）与分隔（{@code DelimitedInferAccuracyTest}）。
 * 本类补齐剩下三条链路——「多样例 × 逐项核对」（列数/列名/建议生成器），
 * 而不是各链路的单点功能测试。
 *
 * <p>评测对象是**建议生成器**（{@code TableColumn.generator}）而非语义名：
 * 生成器才是草稿脚本里真正落地的东西，语义名是它的中间产物。
 */
class TableInferAccuracyTest {

    private static final List<String> EXPECTED_NAMES =
            List.of("custNo", "name", "age", "balance", "openDate");

    private static final List<String> EXPECTED_GENERATORS =
            List.of("str", "str", "int", "decimal", "date");

    /** 文件型（Excel/JSON）两条链路的语义名：整数列叫「数字」。 */
    private static final List<String> FILE_SEMANTICS =
            List.of("文本", "文本", "数字", "小数", "日期");

    /** DB 链路的语义名：整数列叫「整数」（标签不统一不影响生成器，故分开断言）。 */
    private static final List<String> DB_SEMANTICS =
            List.of("文本", "文本", "整数", "小数", "日期");

    /** 建议生成器只能是内置生成器名——不能臆造。 */
    private static final List<String> KNOWN_GENERATORS =
            List.of("str", "int", "decimal", "date", "bool", "enum", "seq", "phone", "email");

    /**
     * 造一张带表头与类型的 Excel（用 POI 写真实单元格类型，不靠文本猜）。
     *
     * <p>日期列必须带**日期数字格式**：xlsx 里的日期本质是「序列号 + 数字格式」，
     * 没有格式就只是一串数字，与「金额 20260101」无法区分——本项目自己的
     * {@code ExcelSink} 写日期时同样会套 {@code yyyy-mm-dd} 格式，
     * 反推必须认得出自家产物。
     */
    private static Path writeExcel(Path dir, String name) throws Exception {
        Path file = dir.resolve(name);
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Sheet1");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("custNo");
            header.createCell(1).setCellValue("name");
            header.createCell(2).setCellValue("age");
            header.createCell(3).setCellValue("balance");
            header.createCell(4).setCellValue("openDate");
            CellStyle dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd"));
            for (int i = 1; i <= 3; i++) {
                Row row = sheet.createRow(i);
                row.createCell(0).setCellValue("C000" + i);
                row.createCell(1).setCellValue("客户" + i);
                row.createCell(2).setCellValue(30 + i);
                row.createCell(3).setCellValue(1000.5 * i);
                var dateCell = row.createCell(4);
                dateCell.setCellValue(java.time.LocalDate.of(2026, 1, i));
                dateCell.setCellStyle(dateStyle);
            }
            try (OutputStream out = Files.newOutputStream(file)) {
                workbook.write(out);
            }
        }
        return file;
    }

    /**
     * 造一张**文本形态日期**的 Excel（从 CSV 导入、或程序写字符串时的常见形态）。
     *
     * <p>CSV 与 JSON 两条链路都认 {@code yyyy-MM-dd} / {@code yyyyMMdd} 文本日期，
     * Excel 这条此前只认「数字 + 日期格式」，于是同一份数据换个载体，
     * 建议生成器就从 {@code date} 退化成 {@code str}。
     */
    private static Path writeExcelWithTextDate(Path dir, String name) throws Exception {
        Path file = dir.resolve(name);
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Sheet1");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("custNo");
            header.createCell(1).setCellValue("name");
            header.createCell(2).setCellValue("age");
            header.createCell(3).setCellValue("balance");
            header.createCell(4).setCellValue("openDate");
            for (int i = 1; i <= 3; i++) {
                Row row = sheet.createRow(i);
                row.createCell(0).setCellValue("C000" + i);
                row.createCell(1).setCellValue("客户" + i);
                row.createCell(2).setCellValue(30 + i);
                row.createCell(3).setCellValue(1000.5 * i);
                row.createCell(4).setCellValue("2026-01-0" + i);
            }
            try (OutputStream out = Files.newOutputStream(file)) {
                workbook.write(out);
            }
        }
        return file;
    }

    /**
     * 建一张 H2 表。
     *
     * <p>标识符**加引号**以保留大小写：H2（与 Oracle 等一批库）会把未加引号的
     * 标识符折叠成大写，那不是反推的锅，是数据库的规矩——单独用一条用例钉住
     * 这个行为（见 {@link #dbKeepsMetadataNameVerbatim}）。
     */
    private static Connection openDb() throws Exception {
        return DriverManager.getConnection("jdbc:h2:mem:acc_db;DB_CLOSE_DELAY=-1", "sa", "");
    }

    private static void createTable(Connection connection, boolean quoted) throws Exception {
        try (Statement statement = connection.createStatement()) {
            // 内存库在 JVM 存活期内不销毁（DB_CLOSE_DELAY=-1），先清掉同名表
            statement.execute("DROP TABLE IF EXISTS \"customer\"");
            statement.execute("DROP TABLE IF EXISTS plain");
            if (quoted) {
                statement.execute("""
                        CREATE TABLE "customer" (
                          "custNo" VARCHAR(16) PRIMARY KEY,
                          "name" VARCHAR(32),
                          "age" INT,
                          "balance" DECIMAL(12,2),
                          "openDate" DATE
                        )
                        """);
            } else {
                statement.execute("""
                        CREATE TABLE plain (
                          custNo VARCHAR(16) PRIMARY KEY,
                          name VARCHAR(32),
                          age INT,
                          balance DECIMAL(12,2),
                          openDate DATE
                        )
                        """);
            }
            statement.execute("INSERT INTO " + (quoted ? "\"customer\"" : "plain")
                    + " VALUES ('C0001','客户1',31,1000.50,DATE '2026-01-01')");
        }
    }

    /** Excel 反推：列数、列名、语义、建议生成器逐项核对。 */
    @Test
    void excelInferenceIsAccurate(@TempDir Path dir) throws Exception {
        ExcelInferrer.Inference inference = ExcelInferrer.infer(writeExcel(dir, "客户.xlsx"));

        assertEquals(EXPECTED_NAMES.size(), inference.columns().size(), "列数");
        assertEquals(EXPECTED_NAMES,
                inference.columns().stream().map(TableColumn::name).toList(), "列名");
        assertEquals(FILE_SEMANTICS,
                inference.columns().stream().map(TableColumn::semantic).toList(), "语义");
        assertEquals(EXPECTED_GENERATORS,
                inference.columns().stream().map(TableColumn::generator).toList(), "建议生成器");
    }

    /** Excel 里的文本日期也要判成日期——与 CSV / JSON 两条链路保持一致。 */
    @Test
    void excelTextDateColumnIsAlsoDate(@TempDir Path dir) throws Exception {
        ExcelInferrer.Inference inference =
                ExcelInferrer.infer(writeExcelWithTextDate(dir, "文本日期.xlsx"));

        assertEquals(EXPECTED_NAMES,
                inference.columns().stream().map(TableColumn::name).toList(), "列名");
        assertEquals(EXPECTED_GENERATORS,
                inference.columns().stream().map(TableColumn::generator).toList(),
                "文本形态的日期列应建议 date，而不是退化成 str");
    }

    /** JSON 反推：数组对象逐键核对。 */
    @Test
    void jsonInferenceIsAccurate(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("客户.json");
        Files.writeString(file, """
                [
                  {"custNo":"C0001","name":"客户1","age":31,"balance":1000.50,"openDate":"2026-01-01"},
                  {"custNo":"C0002","name":"客户2","age":32,"balance":2001.00,"openDate":"2026-01-02"}
                ]
                """, StandardCharsets.UTF_8);

        JsonInferrer.Inference inference = JsonInferrer.infer(file);
        assertEquals(EXPECTED_NAMES.size(), inference.columns().size(), "列数");
        assertEquals(EXPECTED_NAMES,
                inference.columns().stream().map(TableColumn::name).toList(), "列名");
        assertEquals(FILE_SEMANTICS,
                inference.columns().stream().map(TableColumn::semantic).toList(), "语义");
        assertEquals(EXPECTED_GENERATORS,
                inference.columns().stream().map(TableColumn::generator).toList(), "建议生成器");
    }

    /** DB 反推（H2）：列名、主键、语义、建议生成器逐项核对。 */
    @Test
    void dbInferenceIsAccurate() throws Exception {
        try (Connection connection = openDb()) {
            createTable(connection, true);

            DbInferrer.Inference inference = DbInferrer.infer(connection, "customer");
            assertEquals(EXPECTED_NAMES.size(), inference.columns().size(), "列数");
            assertEquals(EXPECTED_NAMES,
                    inference.columns().stream().map(TableColumn::name).toList(), "列名");
            assertEquals("custNo", inference.primaryKey(), "主键");
            assertEquals(DB_SEMANTICS,
                    inference.columns().stream().map(TableColumn::semantic).toList(), "语义");
            assertEquals(EXPECTED_GENERATORS,
                    inference.columns().stream().map(TableColumn::generator).toList(), "建议生成器");
        }
    }

    /**
     * 反推**不擅自改名**：列名就是元数据里的名字。
     *
     * <p>未加引号的标识符被数据库折叠成大写（H2/Oracle 的规矩，与反推无关），
     * 反推照实报告，不能自作聪明改成驼峰——那会让草稿里的字段名与库里对不上。
     */
    @Test
    void dbKeepsMetadataNameVerbatim() throws Exception {
        try (Connection connection = openDb()) {
            createTable(connection, false);

            DbInferrer.Inference inference = DbInferrer.infer(connection, "plain");
            assertEquals(List.of("CUSTNO", "NAME", "AGE", "BALANCE", "OPENDATE"),
                    inference.columns().stream().map(TableColumn::name).toList(),
                    "列名应与数据库元数据逐字一致（此处元数据是大写）");
            assertEquals("CUSTNO", inference.primaryKey(), "主键名同样照实报告");
        }
    }

    /** 三条链路的建议生成器都应是**已知类型**（不出现臆造的类型名）。 */
    @Test
    void allSuggestedGeneratorsAreKnown(@TempDir Path dir) throws Exception {
        List<TableColumn> excel = ExcelInferrer.infer(writeExcel(dir, "a.xlsx")).columns();
        Path jsonFile = dir.resolve("a.json");
        Files.writeString(jsonFile, """
                [{"custNo":"C0001","name":"客户1","age":31,"balance":1000.50,"openDate":"2026-01-01"}]
                """, StandardCharsets.UTF_8);
        List<TableColumn> json = JsonInferrer.infer(jsonFile).columns();

        List<TableColumn> db;
        try (Connection connection = openDb()) {
            createTable(connection, true);
            db = DbInferrer.infer(connection, "customer").columns();
        }

        for (TableColumn column : excel) {
            assertTrue(KNOWN_GENERATORS.contains(column.generator()),
                    "Excel 建议了未知生成器：" + column.generator());
        }
        for (TableColumn column : json) {
            assertTrue(KNOWN_GENERATORS.contains(column.generator()),
                    "JSON 建议了未知生成器：" + column.generator());
        }
        for (TableColumn column : db) {
            assertTrue(KNOWN_GENERATORS.contains(column.generator()),
                    "DB 建议了未知生成器：" + column.generator());
        }
    }

    /**
     * 建议的生成器要**真的进得了草稿脚本**：草稿写出来后能被加载，
     * 且字段类型与建议逐一对应。
     *
     * <p>这是「建议生成器才算数」的落点——语义名只是注释，字段类型才是会跑的东西。
     */
    @Test
    void suggestedGeneratorsLandInLoadableDraft(@TempDir Path dir) throws Exception {
        ExcelInferrer.Inference excel = ExcelInferrer.infer(writeExcel(dir, "草稿.xlsx"));
        Path jsonFile = dir.resolve("草稿.json");
        Files.writeString(jsonFile, """
                [{"custNo":"C0001","name":"客户1","age":31,"balance":1000.50,"openDate":"2026-01-01"}]
                """, StandardCharsets.UTF_8);
        JsonInferrer.Inference json = JsonInferrer.infer(jsonFile);
        DbInferrer.Inference db;
        try (Connection connection = openDb()) {
            createTable(connection, true);
            db = DbInferrer.infer(connection, "customer");
        }

        assertDraftMatches(dir, "excel.groovy",
                DraftScript.excel(excel.columns()), excel.columns());
        assertDraftMatches(dir, "json.groovy",
                DraftScript.json(json.columns()), json.columns());
        assertDraftMatches(dir, "db.groovy",
                DraftScript.db(db.columns(), "customer"), db.columns());
    }

    /** 草稿可加载，且加载后的字段类型与建议生成器逐项一致。 */
    private static void assertDraftMatches(Path dir, String fileName, String draft,
                                           List<TableColumn> columns) throws Exception {
        Path script = dir.resolve(fileName);
        Files.writeString(script, draft, StandardCharsets.UTF_8);

        ScriptDef def = new ScriptLoader().load(script);
        assertEquals(1, def.entities().size(), fileName + " 应有一个实体");
        List<String> types = def.entities().get(0).fields().stream()
                .map(field -> field.type()).toList();
        assertEquals(columns.stream().map(TableColumn::generator).toList(), types,
                fileName + " 草稿里的字段类型应与建议生成器一致");
    }
}
