package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.Engine;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkContextImpl;
import com.bb_docs.hermitix.seed.plugin.builtin.DecimalGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.EnumGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.RefGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.CsvSink;
import com.bb_docs.hermitix.seed.plugin.builtin.ExcelSink;
import com.bb_docs.hermitix.seed.plugin.builtin.FixedFileSink;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 性能基线：验证「**全程流式，内存与行数无关**」（见 docs/04 §9、docs/11 §10）。
 *
 * <p>断言刻意留得很宽（堆增量远小于数据总量即可），目的是抓「不小心把整批行留在内存里」
 * 这类灾难性回归，而不是做精确基准。实测数值记入 `docs/27-性能基线记录.md`。
 */
class StreamingPerformanceTest {

    private static final Charset GBK = Charset.forName("GBK");
    private static final int ROWS = 300_000;
    private static final int WIDTH = 36;   // 12 + 10 + 14

    private static GeneratorRegistry generators() {
        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(new SeqGenerator());
        registry.register(new DecimalGenerator());
        return registry;
    }

    private static EntityDef reconciliation(int rows) {
        return new EntityDef("对账", rows, List.of(
                new FieldDef("orderNo", "seq", Map.of("prefix", "OD", "width", 10)),
                new FieldDef("custId", "seq", Map.of("prefix", "C", "width", 8)),
                new FieldDef("amount", "decimal", Map.of("min", 1, "max", 999999, "scale", 2))),
                List.of());
    }

    private static List<ColumnSpec> layout() {
        return List.of(
                ColumnSpec.leftText("orderNo", 0, 12),
                ColumnSpec.leftText("custId", 12, 10),
                new ColumnSpec("amount", 22, 14, ColumnSpec.Align.RIGHT, '0', "0.00", 2));
    }

    private static long usedHeap() {
        Runtime runtime = Runtime.getRuntime();
        for (int i = 0; i < 3; i++) {
            System.gc();
        }
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static long toMb(long bytes) {
        return bytes / 1024 / 1024;
    }


    @Test
    void fixedFileGenerationIsStreaming(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("大文件.txt");
        Engine engine = new Engine(generators(), Map.of(), 20261108L);

        long before = usedHeap();
        long start = System.nanoTime();
        engine.run(reconciliation(ROWS), new FixedFileSink(), new SinkContextImpl(out, GBK, Map.of(
                "columns", layout(), "lineSep", "LF")));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        long deltaMb = toMb(usedHeap() - before);

        long expectedBytes = (long) ROWS * (WIDTH + 1);   // 每行 WIDTH 字节 + 1 换行
        assertEquals(expectedBytes, Files.size(out), "定长文件字节数应精确等于 行数×(宽度+换行)");
        System.out.println("[定长] 行数=" + ROWS + "  耗时=" + elapsedMs + "ms  堆增量=" + deltaMb + "MB");

        assertTrue(deltaMb < 100,
                "流式生成不应把整批行留在内存：堆增量 " + deltaMb + "MB（数据总量 "
                        + toMb(expectedBytes) + "MB）");
    }

    @Test
    void csvGenerationIsStreaming(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("大文件.csv");
        Engine engine = new Engine(generators(), Map.of(), 20261108L);

        long before = usedHeap();
        long start = System.nanoTime();
        engine.run(reconciliation(ROWS), new CsvSink(), new SinkContextImpl(out, GBK, Map.of()));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        long deltaMb = toMb(usedHeap() - before);

        try (var lines = Files.lines(out, GBK)) {
            assertEquals(ROWS, lines.count(), "CSV 行数应精确匹配");
        }
        System.out.println("[CSV ] 行数=" + ROWS + "  耗时=" + elapsedMs + "ms  堆增量=" + deltaMb + "MB");
        assertTrue(deltaMb < 100, "CSV 生成也应是流式：堆增量 " + deltaMb + "MB");
    }

    @Test
    void excelGenerationIsStreaming(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("大表.xlsx");
        Engine engine = new Engine(generators(), Map.of(), 20261108L);

        long before = usedHeap();
        long start = System.nanoTime();
        engine.run(reconciliation(ROWS), new ExcelSink(), new SinkContextImpl(out, GBK, Map.of()));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        long deltaMb = toMb(usedHeap() - before);

        assertTrue(Files.size(out) > 0, "Excel 应产出非空文件");
        System.out.println("[Excel] 行数=" + ROWS + "  耗时=" + elapsedMs + "ms  堆增量=" + deltaMb + "MB");
        assertTrue(deltaMb < 150, "Excel（SXSSF 流式）不应爆内存：堆增量 " + deltaMb
                + "MB（xlsx 体积 " + toMb(Files.size(out)) + "MB）");
    }

    /**
     * 关联取值池的内存曲线：这是唯一**可能真爆内存**的地方（池里缓存被引用实体的行）。
     *
     * <p>让订单逐行一对一引用 100 万行客户、且池容量只有 10 万，验证：
     * 内存受**池容量**约束，而不是受「被引用行数」约束。
     */
    @Test
    void associationPoolIsBoundedByCapacityNotByRowCount() {
        int customerRows = 1_000_000;
        int orderRows = 1_000_000;
        EntityDef customer = new EntityDef("客户", customerRows, List.of(
                new FieldDef("custNo", "seq", Map.of("prefix", "C", "width", 10)),
                new FieldDef("等级", "enum", Map.of("values", List.of("金卡", "银卡", "普通")))),
                List.of());
        EntityDef order = new EntityDef("订单", orderRows, List.of(
                new FieldDef("orderNo", "seq", Map.of("prefix", "OD", "width", 10)),
                new FieldDef("custNo", "ref",
                        Map.of("from", "客户", "field", "custNo", "by", "mod(50000)"))),
                List.of());

        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(new SeqGenerator());
        registry.register(new EnumGenerator());
        registry.register(new RefGenerator());

        // 池容量 10 万（与 RunService 的默认一致），但被引用的行有 100 万行
        Engine engine = new Engine(registry, Map.of(), 20261108L, List.of(customer, order), 100_000);

        List<String> firstThree = new java.util.ArrayList<>();
        long before = usedHeap();
        long start = System.nanoTime();
        engine.generate(order, row -> {
            if (row.rowIndex() < 3) {
                firstThree.add(row.value("custNo").asText());
            }
        });
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        long deltaMb = toMb(usedHeap() - before);

        // 关联取值正确：订单第 i 行取到客户第 i 行的 custNo
        assertEquals(List.of("C0000000001", "C0000000002", "C0000000003"), firstThree);
        System.out.println("[关联] 订单=" + orderRows + " 行，引用客户 " + customerRows
                + " 行，池容量=100000  耗时=" + elapsedMs + "ms  堆增量=" + deltaMb + "MB");

        assertTrue(deltaMb < 150, "池应按容量有界，而不是随被引用行数增长：堆增量 " + deltaMb
                + "MB（若无界缓存 100 万行，可达数百 MB）");
    }

    /**
     * 池容量取舍曲线（docs/27 §5 最后一项待补）：同一份数据、不同池容量下的内存。
     *
     * <p>目的不是找最优值，而是确认「**内存与容量成正比、与被引用行数无关**」——
     * 这是池必须有界的量化证据。容量翻倍，堆增量应大致翻倍。
     */
    @Test
    void poolMemoryTracksCapacityNotReferencedRowCount() {
        int customerRows = 1_000_000;
        int orderRows = 1_000_000;

        EntityDef customer = new EntityDef("客户", customerRows, List.of(
                new FieldDef("custNo", "seq", Map.of("prefix", "C", "width", 10)),
                new FieldDef("等级", "enum", Map.of("values", List.of("金卡", "银卡", "普通")))),
                List.of());
        EntityDef order = new EntityDef("订单", orderRows, List.of(
                new FieldDef("orderNo", "seq", Map.of("prefix", "OD", "width", 10)),
                new FieldDef("custNo", "ref",
                        Map.of("from", "客户", "field", "custNo", "by", "mod(50000)"))),
                List.of());

        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(new SeqGenerator());
        registry.register(new EnumGenerator());
        registry.register(new RefGenerator());

        // 容量升 10 倍，内存必须同步升。
        //
        // 注意测量口径：**不能在生成结束后 gc 再测**——池里的行到那时已全部可回收，
        // 三种容量都会测出 0 MB（实测就是如此）。改为记录生成**过程中**堆的最大占用
        // （totalMemory 的峰值），它反映「池确实按容量驻留了那么多行」。
        long[] peakMb = new long[3];
        int[] capacities = {10_000, 100_000, 1_000_000};
        for (int i = 0; i < capacities.length; i++) {
            long before = usedHeap();
            long peak = before;
            final long[] box = {peak};
            new Engine(registry, Map.of(), 20261108L, List.of(customer, order), capacities[i])
                    .generate(order, row -> {
                        // 每 5 万行采样一次当前占用，取峰值（采样本身不持有行）
                        if (row.rowIndex() % 50_000 == 0) {
                            long now = usedHeap();
                            if (now > box[0]) {
                                box[0] = now;
                            }
                        }
                    });
            peakMb[i] = toMb(box[0] - before);
            System.out.println("[池容量] 上限=" + capacities[i] + "  生成期堆峰值增量=" + peakMb[i] + "MB");
        }

        // 断言「堆峰值单调增」在实测中不稳定：totalMemory() 是 JVM 向 OS 要了多少内存，
        // 有粒度且会饱和（实测 10 万→13MB、100 万→13MB 就顶住了），
        // 稍稍加重每行的字节数（如给池加两个统计字段）都会让 100 万那档提前撞到同一平台期。
        // 这种测量口径区分不了「驻留行数」，只会产出随机红绿。改为直接断言**池的驻留行数**
        // ——那才是这条测试想守的东西。
        // 但池的「驻留行数」必须真的按容量走：每个容量跑完后问池自己要 size()。
        // 这样守的是 LRU 上界，而不是我自己写进数组里的数字。
        // 池驻留 = min(容量, **实际被引用的不同行数**)。这才是「有界」的真正含义：
        // 既不超过容量上限，也不会为了填满容量去缓存没人引用过的行。
        // 本场景的 ref 是 mod(50000)，虽客户有 100 万行，实际只会碰其中 5 万行。
        assertEquals(50_000, poolSizeAfterRun(customer, order, 100_000),
                "驻留应取 min(容量, 实际引用行数)，而不是实体总行数");
        assertEquals(50_000, poolSizeAfterRun(customer, order, 1_000_000),
                "容量远大于实际引用行数时，驻留就是实际引用行数");

        // 换成引用全部 100 万行，池才该跟着容量长
        EntityDef wide = new EntityDef("客户", customer.rows(), List.of(
                new FieldDef("custNo", "seq", Map.of("prefix", "C", "width", 10))), List.of());
        EntityDef wideOrder = new EntityDef("订单", order.rows(), List.of(
                new FieldDef("orderNo", "seq", Map.of("prefix", "OD", "width", 10)),
                new FieldDef("custNo", "ref",
                        Map.of("from", "客户", "field", "custNo", "by", "oneToOne"))), List.of());
        assertEquals(1_000_000, poolSizeAfterRun(wide, wideOrder, 1_000_000),
                "容量与实际引用行数都够大时，驻留应等于容量");
        assertEquals(100_000, poolSizeAfterRun(wide, wideOrder, 100_000),
                "容量成为瓶颈时应恰好等于容量");
        assertTrue(peakMb[0] < 100, "小容量池不应占太多内存：" + peakMb[0] + "MB");
        assertTrue(peakMb[1] < 400 && peakMb[2] < 400,
                "容量等于被引用行数时也不该到数百 MB：" + peakMb[1] + "/" + peakMb[2] + "MB");
    }

    /**
     * 分片并行的**正确性**护栏：行号序列必须与串行逐行一致（见 docs/11 §9）。
     *
     * <p>原想在这里加「内存不能随分片增长」的断言来守住流式承诺，但**实测下来做不到**：
     * 早先「每片算完塞进 List」的实现，用 {@link #usedHeap()} 测出 0 MB（它内部
     * {@code System.gc()} 把临时 List 收掉了），用「线程累计分配字节」测出 1324 MB，
     * 与流式实现的 1321 MB 几乎无差——累计分配统计的是**吞吐**，不是**驻留**。
     * 两者都区分不了缓冲/流式，所以这个测试不假装能守住内存，只守住**顺序与取值**；
     * 内存那条由 docs/27 记录的真实对照实验（200 万行 / 4 片：808 MB → 0 MB）背书。
     */
    @Test
    void shardedGenerationMatchesSerialRowByRow() {
        int rows = 200_000;
        EntityDef entity = reconciliation(rows);

        List<Long> serial = new java.util.ArrayList<>();
        new Engine(generators(), Map.of(), 20261108L).generate(entity,
                row -> serial.add(row.rowIndex()));

        for (int shards : new int[] {2, 4, 8, 16}) {
            List<Long> sharded = new java.util.ArrayList<>();
            long start = System.nanoTime();
            new Engine(generators(), Map.of(), 20261108L).generateSharded(entity, shards,
                    row -> sharded.add(row.rowIndex()));
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            System.out.println("[分片] 分片=" + shards + "  耗时=" + elapsedMs + "ms");
            assertEquals(serial, sharded, "分片 " + shards + " 的行号序列必须与串行一致（升序、无缺漏）");
        }
    }

    /**
     * 重算率随池容量的变化曲线（docs/27 §7「重算率未测」的闭环）。
     *
     * <p>池是 **LRU 有界**的：被引用行数远大于容量时必然淘汰，下次引用又要重算。
     * 重算只花 CPU（行求值是纯函数、结果一致），但它是池容量这个旋钮的**代价**——
     * 此前只有内存曲线、没有代价曲线，容量默认值缺乏依据。
     *
     * <p>这里直接统计 {@code RowPool} 的命中/未命中，不依赖时间与内存，稳定可复现。
     */
    @Test
    void poolMissRateFallsAsCapacityGrows() {
        // 5 万客户、20 万订单一对一引用：引用远多于被引用行，必然淘汰
        EntityDef customer = new EntityDef("客户", 50_000, List.of(
                new FieldDef("custNo", "seq", Map.of("prefix", "C", "width", 6))), List.of());
        EntityDef order = new EntityDef("订单", 200_000, List.of(
                new FieldDef("orderNo", "seq", Map.of("prefix", "OD", "width", 8)),
                new FieldDef("custNo", "ref",
                        Map.of("from", "客户", "field", "custNo", "by", "mod(50000)"))), List.of());

        double tiny = missRateFor(customer, order, 1_000);
        double mid = missRateFor(customer, order, 10_000);
        double roomy = missRateFor(customer, order, 50_000);
        System.out.printf("重算率：容量 1 千 → %.1f%% ；1 万 → %.1f%% ；5 万(=被引用行数) → %.1f%%%n",
                tiny * 100, mid * 100, roomy * 100);

        assertTrue(roomy < tiny, "容量越大重算应越少");
        // LRU 装得下全部被引用行也不等于零重算：random-ish 的引用序列会先淘汰
        // 后面还要用的行。这一条正是「池不是银弹」的量化证据。
        assertTrue(roomy < 0.5, "容量够大时重算应低于一半，否则池白建；实际 " + roomy);
    }

    private static double missRateFor(EntityDef customer, EntityDef order, int capacity) {
        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(new SeqGenerator());
        registry.register(new RefGenerator());
        Engine engine = new Engine(registry, Map.of(), 20261108L,
                List.of(customer, order), capacity);
        engine.generate(order, row -> {
        });
        return engine.poolMissRate();
    }

    /** 跑一遍后问池自己要驻留行数：capacity 就是上限。 */
    private static int poolSizeAfterRun(EntityDef customer, EntityDef order, int capacity) {
        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(new SeqGenerator());
        registry.register(new EnumGenerator());
        registry.register(new RefGenerator());
        Engine engine = new Engine(registry, Map.of(), 20261108L,
                List.of(customer, order), capacity);
        engine.generate(order, row -> {
        });
        return engine.poolSize();
    }
}
