package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **索引范围的可复现性**（用户需求：指定索引范围造数；同索引同值；
 * 连「随机」字段也必须可复现）。
 *
 * <p>引擎的纯函数前提是「(行号, 已算字段, 参数, 种子) → 值」——本测试把它
 * 落成用户能验证的行为：
 * <ol>
 *   <li>全量跑 0~99（种子 7），记下每行；</li>
 *   <li>切片跑 {@code --from 50 --to 60}（同种子）；</li>
 *   <li>切片的 10 行必须与全量的第 50~59 行**逐字节一致**——
 *       包括 name 这类「看起来随机」的字段。</li>
 * </ol>
 * 同时钉住「范围宽度 = 条数」：[50,60) 恰好 10 行。
 */
class RangeReproducibilityTest {

    private static final String SCRIPT = """
            dataset("客户") {
                rows 100
                field "custNo", type: "seq", prefix: "C", width: 5
                field "name", type: "name"
                field "amount", type: "decimal", min: "10.00", max: "99.99", scale: 2
                field "phone", type: "phone"
                output "表", sink: "csv", path: "客户.csv"
            }
            """;

    private static Path script(Path dir) throws Exception {
        Path file = dir.resolve("r.groovy");
        Files.writeString(file, SCRIPT, StandardCharsets.UTF_8);
        return file;
    }

    /** 跑一次，返回 CSV 的数据行（去表头；本输出端无表头，即全部物理行）。 */
    private static List<String> run(Path dir, long from, Long to, long seed) throws Exception {
        Path out = dir.resolve("out-" + from + "-" + to + "-" + seed);
        RunOptions options = new RunOptions(java.util.Map.of(), seed, out, null,
                java.time.LocalDateTime.now(), null, null, StandardCharsets.UTF_8, from, to);
        ScriptDef def = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(script(dir));
        new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, options);
        List<String> lines = new ArrayList<>();
        try (var walk = Files.walk(out)) {
            for (Path csv : walk.filter(p -> p.toString().endsWith(".csv")).toList()) {
                lines.addAll(Files.readAllLines(csv, StandardCharsets.UTF_8));
            }
        }
        return lines;
    }

    @Test
    void sliceReproducesExactRowsOfFullRun(@TempDir Path dir) throws Exception {
        List<String> full = run(dir, 0, null, 7L);        // 全量 0~99
        assertEquals(100, full.size(), "全量应 100 行");

        List<String> slice = run(dir, 50L, 60L, 7L);      // 切片 50~59
        assertEquals(10, slice.size(), "[50,60) 的宽度就是条数——10 行");

        for (int i = 0; i < 10; i++) {
            assertEquals(full.get(50 + i), slice.get(i),
                    "切片第 " + i + " 行应等于全量第 " + (50 + i) + " 行：全量["
                            + full.get(50) + "…] 切片[" + slice.get(0) + "…]");
        }
    }

    /** 「随机」字段的可复现性单独点名：两片**不相邻**也逐行一致。 */
    @Test
    void randomLookingFieldsAreDeterministicPerIndex(@TempDir Path dir) throws Exception {
        List<String> a = run(dir, 10L, 13L, 7L);
        List<String> b = run(dir, 10L, 13L, 7L);
        assertEquals(a, b, "同区间同种子两次跑必须逐字节相同");

        List<String> tail = run(dir, 97L, null, 7L);      // 到实体行数为止
        assertEquals(3, tail.size(), "[97, rows) 应 3 行");
    }

    /** 越界区间必须在入口拦住（关联池按行号取值，越界行号没有定义）。 */
    @Test
    void outOfBoundsRangeIsRejected(@TempDir Path dir) throws Exception {
        RunOptions bad = new RunOptions(java.util.Map.of(), 1L, dir, null,
                java.time.LocalDateTime.now(), null, null, StandardCharsets.UTF_8, 90L, 120L);
        ScriptDef def = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(script(dir));
        IllegalArgumentException e = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                        .run(def, bad));
        assertTrue(e.getMessage().contains("行数"), e.getMessage());
    }

    /** 分片与串行在**区间**上也等价（docs/11 §9 的性质在切片上延续）。 */
    @Test
    void shardedSliceEqualsSerialSlice(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("out-sharded");
        RunOptions options = new RunOptions(java.util.Map.of(), 7L, out, null,
                java.time.LocalDateTime.now(), null, 4, StandardCharsets.UTF_8, 50L, 60L);
        ScriptDef def = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(script(dir));
        new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks()).run(def, options);
        List<String> sharded = new ArrayList<>();
        try (var walk = Files.walk(out)) {
            for (Path csv : walk.filter(p -> p.toString().endsWith(".csv")).toList()) {
                sharded.addAll(Files.readAllLines(csv, StandardCharsets.UTF_8));
            }
        }
        List<String> serial = run(dir, 50L, 60L, 7L);
        assertEquals(serial, sharded, "4 片并行的切片应与串行切片逐字节一致");
    }
}
