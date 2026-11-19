package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 端到端验收剧本：把 docs/22 的「订单对账」走查变成**可重跑**的集成测试。
 *
 * <p>一次串起：Groovy 脚本 → 行号关联 → 定长文件（头行/尾行/分卷）→ 入库 → 每行一图 →
 * 运行清单 → 核验 → 复现，并做**跨产物一致性**检查。
 */
class EndToEndWalkthroughTest {

    private static final Charset GBK = Charset.forName("GBK");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 8, 14, 30, 5);
    private static final String URL = "jdbc:h2:mem:walkthrough;DB_CLOSE_DELAY=-1";

    private static final String SCRIPT = """
            dict("客户名") {
                from "inline"
                values "张三", "李四", "王五"
            }

            dataset("客户") {
                rows 5
                field "custNo",   type: "seq", prefix: "C", width: 6
                field "custName", type: "dict", dict: "客户名"

                output "二维码", sink: "image", path: "qrcode/{值:custNo}.png",
                    width: 80, height: 80, qr: "custNo"
            }

            dataset("订单") {
                rows 7
                field "orderNo", type: "seq", prefix: "OD", width: 6
                field "custNo",  type: "ref", from: "客户", field: "custNo", by: "mod(5)"
                field "amount",  type: "decimal", min: 1, max: 999, scale: 2

                output "对账文件", sink: "fixed-file", path: "对账_{seq:2}.txt",
                    lineSep: "LF", split: [maxRows: 3],
                    columns: [
                        [field: "orderNo", at: 0,  len: 8],
                        [field: "custNo",  at: 8,  len: 7],
                        [field: "amount",  at: 15, len: 12, align: "right", pad: "0", impliedScale: 2]
                    ],
                    header: [ code: "H", columns: [ [value: "const:对账明细", at: 1, len: 10] ] ],
                    trailer: [ code: "T", columns: [
                        [value: "count",      at: 1, len: 4,  align: "right", pad: "0"],
                        [value: "sum:amount", at: 5, len: 12, align: "right", pad: "0", impliedScale: 2]
                    ] ]

                output "入库", sink: "jdbc", profile: "test", table: "order_info",
                    columns: [
                        [field: "orderNo", column: "order_no"],
                        [field: "custNo",  column: "cust_no"],
                        [field: "amount",  column: "amount"]
                    ]
            }
            """;

    private static void createTable() throws Exception {
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS order_info");
            // 列名用 snake_case，脚本用 camelCase 字段——靠 columns 映射对上（见 docs/16 §12）
            statement.execute("CREATE TABLE order_info ("
                    + "order_no VARCHAR(20), cust_no VARCHAR(20), amount DECIMAL(14,2))");
        }
    }

    private static void writeWorkspace(Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), """
                encoding: GBK
                outputRoot: out
                database:
                  profiles:
                    test:
                      url: "%s"
                      user: sa
                      password: ""
                """.formatted(URL), StandardCharsets.UTF_8);
    }

    @Test
    void orderReconciliationWalkthrough(@TempDir Path dir) throws Exception {
        createTable();
        writeWorkspace(dir);
        Path scriptFile = dir.resolve("对账.groovy");
        Files.writeString(scriptFile, SCRIPT, StandardCharsets.UTF_8);

        // 脚本不写 encoding / 不写连接串——全部由工作区配置提供
        WorkspaceConfig config = WorkspaceConfig.load(dir);
        ScriptDef def = config.apply(new ScriptLoader().load(scriptFile));

        RunResult result = new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(Map.of(), 20261108L, dir.resolve("out"),
                        config.batchPattern(), NOW, scriptFile.toString()));

        // 1) 定长文件分卷：7 行按每卷 3 行 → 3 卷，每卷各有头行与尾行
        List<Path> fixedFiles = result.files().stream()
                .filter(p -> p.getFileName().toString().startsWith("对账_"))
                .sorted().toList();
        assertEquals(3, fixedFiles.size(), () -> fixedFiles.toString());

        List<String> first = Files.readAllLines(fixedFiles.get(0), GBK);
        assertEquals(5, first.size(), "卷1 = 头行 + 3 明细 + 尾行");
        assertTrue(first.get(0).startsWith("H"), first.get(0));
        assertEquals(27, first.get(1).getBytes(GBK).length, "明细行应恒为 27 字节");
        assertTrue(first.get(1).startsWith("OD000001C000001"), first.get(1));
        assertTrue(first.get(4).startsWith("T0003"), "卷1 汇总应为 3 笔：" + first.get(4));

        // 2) 入库：7 行订单全部落库
        try (Connection connection = DriverManager.getConnection(URL, "sa", "");
             var statement = connection.createStatement();
             ResultSet count = statement.executeQuery("SELECT COUNT(*) FROM order_info")) {
            count.next();
            assertEquals(7, count.getInt(1), "7 行订单应全部入库");
        }

        // 3) 每客户一张二维码
        List<Path> qrcodes = result.files().stream()
                .filter(p -> p.getFileName().toString().endsWith(".png")).toList();
        assertEquals(5, qrcodes.size(), "5 个客户应各有一张二维码");

        // 4) 跨产物一致性：对账文件里出现的客户号，都应有对应二维码
        Set<String> codes = qrcodes.stream()
                .map(p -> p.getFileName().toString()).collect(Collectors.toSet());
        for (Path file : fixedFiles) {
            for (String line : Files.readAllLines(file, GBK)) {
                if (line.startsWith("OD")) {
                    String custNo = line.substring(8, 15).trim();
                    assertTrue(codes.contains(custNo + ".png"),
                            "定长文件里的客户号应能在二维码产物中找到：" + custNo);
                }
            }
        }

        // 5) 运行清单 + 核验
        assertTrue(Files.exists(result.manifest()));
        Verifier.Report verification = Verifier.verify(result.batchDir());
        assertTrue(verification.ok(), () -> verification.results().stream()
                .filter(r -> !r.ok())
                .map(r -> r.name() + "：" + r.detail())
                .toList().toString());

        // 6) 复现（同样应用工作区配置，否则 GBK 与 profile 会丢失）
        Replayer.Report replay = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(result.batchDir(), dir.resolve("replay"), dir);
        assertTrue(replay.ok(), () -> "复现应一致：" + replay.notes());
    }
}
