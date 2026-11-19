package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 多端一致性：**一次运行同时输出全部 6 类**（定长/CSV/Excel/入库/图片），
 * 并断言「**同一行号 → 同一数据**」（见 docs/04 §8、docs/08 的 M4 验收）。
 *
 * <p>做法：以订单号为键，从四个数据端各取一份「订单号 → 金额」，两两比对必须一致。
 */
class MultiSinkConsistencyTest {

    private static final Charset GBK = Charset.forName("GBK");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 8, 14, 30, 5);
    private static final String URL = "jdbc:h2:mem:multisink;DB_CLOSE_DELAY=-1";

    private static final String SCRIPT = """
            dataset("客户") {
                rows 4
                field "custNo", type: "seq", prefix: "C", width: 6
            }

            dataset("订单") {
                rows 6
                field "orderNo", type: "seq", prefix: "OD", width: 6
                field "custNo",  type: "ref", from: "客户", field: "custNo", by: "mod(4)"
                field "amount",  type: "decimal", min: 1, max: 999, scale: 2

                output "定长", sink: "fixed-file", path: "定长_{seq:2}.txt",
                    lineSep: "LF", split: [maxRows: 3],
                    columns: [
                        [field: "orderNo", at: 0,  len: 8],
                        [field: "custNo",  at: 8,  len: 7],
                        [field: "amount",  at: 15, len: 12, align: "right", pad: "0", impliedScale: 2]
                    ]

                output "CSV",   sink: "csv",   path: "订单.csv"
                output "Excel", sink: "excel", path: "订单.xlsx"

                output "入库", sink: "jdbc", profile: "test", table: "order_info",
                    columns: [
                        [field: "orderNo", column: "order_no"],
                        [field: "custNo",  column: "cust_no"],
                        [field: "amount",  column: "amount"]
                    ]

                output "二维码", sink: "image", path: "qr/{值:orderNo}.png",
                    width: 60, height: 60, qr: "orderNo"
            }
            """;

    private static void prepare(Path dir) throws Exception {
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS order_info");
            statement.execute("CREATE TABLE order_info ("
                    + "order_no VARCHAR(20), cust_no VARCHAR(20), amount DECIMAL(14,2))");
        }
        Files.writeString(dir.resolve("hermitix-seed.yaml"), """
                encoding: GBK
                database:
                  profiles:
                    test:
                      url: "%s"
                      user: sa
                      password: ""
                """.formatted(URL), StandardCharsets.UTF_8);
    }

    private static RunResult run(Path dir) throws Exception {
        Path scriptFile = dir.resolve("订单造数.groovy");
        Files.writeString(scriptFile, SCRIPT, StandardCharsets.UTF_8);
        WorkspaceConfig config = WorkspaceConfig.load(dir);
        ScriptDef def = config.apply(new ScriptLoader().load(scriptFile));
        return new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(Map.of(), 20261108L, dir.resolve("out"),
                        config.batchPattern(), NOW, scriptFile.toString()));
    }

    /** 定长文件：订单号(0..8) → 金额(15..27，隐含两位小数)。 */
    private static Map<String, BigDecimal> fromFixedFiles(List<Path> fixedFiles) throws Exception {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (Path file : fixedFiles) {
            for (String line : Files.readAllLines(file, GBK)) {
                if (line.startsWith("OD")) {
                    String orderNo = line.substring(0, 8).trim();
                    BigDecimal amount = new BigDecimal(line.substring(15, 27)).movePointLeft(2);
                    out.put(orderNo, amount);
                }
            }
        }
        return out;
    }

    /** CSV：订单号,客户号,金额。 */
    private static Map<String, BigDecimal> fromCsv(Path csv) throws Exception {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (String line : Files.readAllLines(csv, GBK)) {
            String[] cells = line.split(",", -1);
            if (cells.length >= 3 && cells[0].startsWith("OD")) {
                out.put(cells[0], new BigDecimal(cells[2]));
            }
        }
        return out;
    }

    /** 入库：order_no → amount。 */
    private static Map<String, BigDecimal> fromDatabase() throws Exception {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             var statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT order_no, amount FROM order_info ORDER BY order_no")) {
            while (rows.next()) {
                out.put(rows.getString(1), rows.getBigDecimal(2));
            }
        }
        return out;
    }

    /** Excel：第 0 行是表头，第 0 列订单号、第 2 列金额。 */
    private static Map<String, BigDecimal> fromExcel(Path excel) throws Exception {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        try (Workbook workbook = WorkbookFactory.create(excel.toFile())) {
            Sheet sheet = workbook.getSheetAt(0);
            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                String orderNo = sheet.getRow(r).getCell(0).getStringCellValue();
                double amount = sheet.getRow(r).getCell(2).getNumericCellValue();
                out.put(orderNo, BigDecimal.valueOf(amount).setScale(2, java.math.RoundingMode.HALF_UP));
            }
        }
        return out;
    }

    @Test
    void allSinksProduceTheSameDataPerRow(@TempDir Path dir) throws Exception {
        prepare(dir);
        RunResult result = run(dir);

        List<Path> fixedFiles = result.files().stream()
                .filter(p -> p.getFileName().toString().startsWith("定长_")).sorted().toList();
        assertEquals(2, fixedFiles.size(), "6 行按每卷 3 行应分 2 卷");
        List<Path> images = result.files().stream()
                .filter(p -> p.getFileName().toString().endsWith(".png")).toList();
        assertEquals(6, images.size(), "每行一张二维码");

        Map<String, BigDecimal> fixed = fromFixedFiles(fixedFiles);
        Map<String, BigDecimal> csv = fromCsv(result.batchDir().resolve("订单.csv"));
        Map<String, BigDecimal> db = fromDatabase();
        Map<String, BigDecimal> excel = fromExcel(result.batchDir().resolve("订单.xlsx"));

        assertEquals(6, fixed.size(), "定长应有 6 条订单");
        assertEquals(fixed, csv, "定长与 CSV 应逐行一致");
        assertEquals(fixed, db, "定长与入库应逐行一致");
        assertEquals(fixed, excel, "定长与 Excel 应逐行一致");
    }

    @Test
    void manifestListsOnlyRealFilesAndVerifies(@TempDir Path dir) throws Exception {
        prepare(dir);
        RunResult result = run(dir);

        // 5 类输出里只有 4 类产文件（入库不产）——清单不应出现不存在的路径
        for (Path file : result.files()) {
            assertTrue(Files.exists(file), "清单里的文件都应真实存在：" + file);
        }
        int expectedFiles = 6 /*图片*/ + 2 /*定长分卷*/ + 1 /*CSV*/ + 1 /*Excel*/;
        assertEquals(expectedFiles, result.files().size(),
                () -> result.files().stream().map(p -> p.getFileName().toString())
                        .collect(Collectors.toList()).toString());

        Verifier.Report verification = Verifier.verify(result.batchDir());
        assertTrue(verification.ok(), () -> verification.results().stream()
                .filter(r -> !r.ok()).map(r -> r.name() + "：" + r.detail()).toList().toString());
    }

    @Test
    void replayReproducesAllSinks(@TempDir Path dir) throws Exception {
        prepare(dir);
        RunResult result = run(dir);

        Replayer.Report replay = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(result.batchDir(), dir.resolve("replay"), dir);
        assertTrue(replay.ok(), () -> "复现应一致：" + replay.notes());
    }
}
