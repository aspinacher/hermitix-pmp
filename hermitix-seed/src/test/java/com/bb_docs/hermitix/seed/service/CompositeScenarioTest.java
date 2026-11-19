package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.cli.Main;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 综合场景：把**多个模块的真实交互**串成一条链跑通。
 *
 * <p>为什么值得单列：前面修的大半缺陷都出在**模块交界处**——编码只在某一条路径上应用、
 * 清单被当成可信输入、内置与外部的注册路径不一致。逐类单测各自都绿，
 * 交界处却没人验。本测试刻意选最容易错的组合：
 *
 * <ul>
 *   <li>GBK 定长输出（字节宽度 ≠ 字符宽度）</li>
 *   <li>ref 跨实体关联（取值池惰性重算）</li>
 *   <li>head/trailer 头尾汇总回填（sum 与 count）</li>
 *   <li>同一脚本多 sink（定长 + CSV）要求逐行一致</li>
 *   <li>分片并行结果 == 串行</li>
 *   <li>verify 双向核验 + replay 复现</li>
 * </ul>
 */
class CompositeScenarioTest {

    private static final Charset GBK = Charset.forName("GBK");

    /** 客户（被引用方）+ 订单（引用方，带 GBK 定长与头尾汇总）。 */
    private static final String SCRIPT = """
            dataset("客户") {
                rows 6
                field "custNo", type: "seq", prefix: "C", width: 4
                field "custName", type: "name"
            }

            dataset("订单") {
                rows 12
                field "orderNo", type: "seq", prefix: "OD", width: 6
                field "custNo",  type: "ref", from: "客户", field: "custNo", by: "mod(6)"
                field "amount",  type: "decimal", min: 10, max: 999, scale: 2

                output "定长", sink: "fixed-file", path: "{entity}.txt",
                    encoding: "GBK", lineSep: "LF",
                    columns: [
                        [field: "orderNo", at: 0,  len: 8],
                        [field: "custNo",  at: 8,  len: 6],
                        [field: "amount",  at: 14, len: 12, align: "right", pad: "0", impliedScale: 2]
                    ],
                    header: [ code: "H", columns: [ [value: "const:明细", at: 1, len: 6] ] ],
                    trailer: [ code: "T", columns: [
                        [value: "count",    at: 1, len: 6, align: "right", pad: "0"],
                        [value: "sum:amount", at: 7, len: 14, align: "right", pad: "0", impliedScale: 2]
                    ] ]

                output "CSV", sink: "csv", path: "{entity}.csv", encoding: "GBK"
            }
            """;

    private static Path writeScript(Path dir) throws Exception {
        Path f = dir.resolve("orders.groovy");
        Files.writeString(f, SCRIPT, java.nio.charset.StandardCharsets.UTF_8);
        Path cfg = dir.resolve("hermitix-seed.yaml");
        Files.writeString(cfg, "encoding: GBK\n", java.nio.charset.StandardCharsets.UTF_8);
        return f;
    }

    /** 走 CLI 跑一遍，返回批次目录。 */
    private static Path runViaCli(Path dir, Path outRoot) throws Exception {
        Path script = writeScript(dir);
        int code = new CommandLine(new Main()).execute("run", script.toString(),
                "-o", outRoot.toString(), "--seed", "20261109");
        assertEquals(0, code, "CLI run 应成功");
        try (Stream<Path> walk = Files.walk(outRoot)) {
            return walk.filter(p -> p.getFileName().toString().equals("manifest.json"))
                    .findFirst().orElseThrow().getParent();
        }
    }

    @Test
    void fullChainFromScriptToReplay(@TempDir Path dir) throws Exception {
        Path outRoot = dir.resolve("out");
        Path batch = runViaCli(dir, outRoot);

        // ---- 1) 定长文件：GBK 字节宽度正确 ----
        Path fixed = batch.resolve("订单.txt");
        assertTrue(Files.isRegularFile(fixed), "应产出定长文件");
        List<String> lines = Files.readAllLines(fixed, GBK);
        assertEquals(1 + 12 + 1, lines.size(), "头行 + 12 明细 + 尾行");
        // 每行都是 26 字节（GBK 下中文占 2，这里全 ASCII + 数字，宽度=26）
        for (String line : lines) {
            assertEquals(26, line.getBytes(GBK).length, "每行字节宽度应一致：" + line);
        }

        // ---- 2) ref 关联：订单第 i 行取到客户第 (i mod 6) 行 ----
        // 明细行去掉首尾，逐行核对客户号
        List<String> details = lines.subList(1, lines.size() - 1);
        for (int i = 0; i < details.size(); i++) {
            String row = details.get(i);
            String orderNo = row.substring(0, 8).strip();
            String custNo = row.substring(8, 14).strip();
            assertEquals("OD" + String.format("%06d", i + 1), orderNo, "订单号应连续");
            long expected = (i % 6) + 1;
            assertEquals("C" + String.format("%04d", expected), custNo,
                    "订单第 " + (i + 1) + " 行应引用第 " + expected + " 个客户");
        }

        // ---- 3) 头尾汇总：count 与 sum 回填 ----
        String header = lines.get(0);
        assertTrue(header.startsWith("H"), "头行应以 H 开头");
        String trailer = lines.get(lines.size() - 1);
        assertTrue(trailer.startsWith("T"), "尾行应以 T 开头");
        assertEquals(String.format("%06d", 12), trailer.substring(1, 7),
                "尾行笔数应为 12");
        // 合计：把明细行的金额加起来
        long sum = 0;
        for (String row : details) {
            sum += Long.parseLong(row.substring(14, 26).strip());
        }
        assertEquals(String.format("%014d", sum), trailer.substring(7, 21),
                "尾行合计应等于各行金额之和（含 2 位隐含小数）");

        // ---- 4) CSV 与定长逐行一致（同一行号 → 同一值）----
        Path csv = batch.resolve("订单.csv");
        List<String> csvLines = Files.readAllLines(csv, GBK);
        // 该 output 未声明 header，故 CSV 无表头行，就是 12 行明细
        assertEquals(12, csvLines.size(), "CSV 应为 12 行明细（未声明表头）");
        for (int i = 0; i < details.size(); i++) {
            String[] cells = csvLines.get(i).split(",", -1);   // CSV 无表头，第 i 行就是第 i 条明细
            assertEquals(3, cells.length, "CSV 应 3 列（orderNo, custNo, amount）");
            assertEquals(details.get(i).substring(0, 8).strip(), cells[0].strip(),
                    "同一行号在两个 sink 里订单号必须一致");
            assertEquals(details.get(i).substring(8, 14).strip(), cells[1].strip(),
                    "同一行号在两个 sink 里客户号必须一致");
            // 定长是「隐含 2 位小数的定宽串」，CSV 是「小数形态」——按**数值**比才对
            assertEquals(new java.math.BigDecimal(details.get(i).substring(14, 26).strip())
                            .movePointLeft(2).stripTrailingZeros(),
                    new java.math.BigDecimal(cells[2].strip()).stripTrailingZeros(),
                    "同一行号在两个 sink 里金额必须一致");
        }

        // ---- 5) 分片并行 == 串行 ----
        ScriptDef def = new ScriptLoader().load(dir.resolve("orders.groovy"));
        Map<String, String> serial = collectSerial(def);
        Map<String, String> sharded = collectSharded(def, 4);
        assertEquals(serial, sharded, "分片并行必须与串行逐行一致");

        // ---- 6) verify 双向核验 ----
        Path dup = dir.resolve("dup");
        copyTree(batch, dup);
        int v = new CommandLine(new Main()).execute("verify", dup.toString());
        assertEquals(0, v, "未改动的副本应核验通过");
        // 塞一个清单外文件 → 必须失败
        Files.writeString(dup.resolve("sneaky.txt"), "塞进来的\n");
        int v2 = new CommandLine(new Main()).execute("verify", dup.toString());
        assertEquals(1, v2, "多出清单外文件应核验不通过");

        // ---- 7) replay 复现 ----
        int r = new CommandLine(new Main()).execute("replay", batch.toString(),
                "-o", dir.resolve("replay").toString(), "-w", dir.toString());
        assertEquals(0, r, "同种子 replay 应完全一致");
    }

    /** 串行收集「订单号 → 客户号」。 */
    private static Map<String, String> collectSerial(ScriptDef def) {
        return collect(def, 1);
    }

    private static Map<String, String> collectSharded(ScriptDef def, int shards) {
        return collect(def, shards);
    }

    private static Map<String, String> collect(ScriptDef def, int shards) {
        var engine = new com.bb_docs.hermitix.seed.kernel.Engine(
                DefaultPlugins.generators(), Map.of(), 20261109L, def.entities(), 100_000);
        Map<String, String> seen = new TreeMap<>();
        for (var entity : def.entities()) {
            if (!"订单".equals(entity.name())) {
                continue;
            }
            java.util.function.Consumer<RowData> consumer = row ->
                    seen.put(row.value("orderNo").asText(), row.value("custNo").asText());
            if (shards <= 1) {
                engine.generate(entity, consumer);
            } else {
                engine.generateSharded(entity, shards, consumer);
            }
        }
        return seen;
    }

    private static void copyTree(Path from, Path to) throws Exception {
        try (Stream<Path> walk = Files.walk(from)) {
            walk.forEach(src -> {
                try {
                    Path dest = to.resolve(from.relativize(src).toString());
                    if (Files.isDirectory(src)) {
                        Files.createDirectories(dest);
                    } else {
                        Files.createDirectories(dest.getParent());
                        Files.copy(src, dest);
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }
    }
}
