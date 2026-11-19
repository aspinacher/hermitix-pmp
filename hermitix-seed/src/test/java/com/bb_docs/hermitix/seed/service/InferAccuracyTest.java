package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.infer.FixedLengthInferrer;
import com.bb_docs.hermitix.seed.plugin.builtin.FixedLayout;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 反推正确率评测（见 docs/13 §7）：用**已知布局**生成样例 → 反推 → 按列核对边界。
 *
 * <p>分两类：
 * <ul>
 *   <li><b>形态规整的样例</b>（有空白分隔或类型跃变）——断言**逐列完全正确**；</li>
 *   <li><b>固有难点</b>（相邻同类字段、无分隔无跃变）——只测量并打印，如实记为已知限制，
 *       不作断言（免得把限制伪装成通过）。</li>
 * </ul>
 */
class InferAccuracyTest {

    private static final Charset GBK = Charset.forName("GBK");

    /** 一个评测样例：期望布局 + 若干行的列取值（String 或 BigDecimal）。 */
    private record SampleCase(String name, Charset encoding, List<ColumnSpec> layout, List<Object[]> rows) {
    }

    private static Path writeSample(Path dir, SampleCase sample) throws Exception {
        FixedLayout layout = FixedLayout.of(sample.layout());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < sample.rows().size(); i++) {
            Object[] values = sample.rows().get(i);
            List<RowData.NamedValue> cells = new ArrayList<>(values.length);
            for (int j = 0; j < values.length; j++) {
                Object value = values[j];
                cells.add(new RowData.NamedValue(sample.layout().get(j).field(),
                        value instanceof BigDecimal decimal
                                ? Value.ofDecimal(decimal)
                                : Value.of(String.valueOf(value))));
            }
            out.write(layout.encode(new RowData("样", i, i, cells), sample.encoding()));
            out.write('\n');
        }
        Path file = dir.resolve(sample.name() + ".txt");
        Files.write(file, out.toByteArray());
        return file;
    }

    /** 形态规整的样例：有空白分隔，或有「数字↔非数字」的类型跃变。 */
    private static List<SampleCase> wellFormedCases() {
        return List.of(
                // GBK：数字 → 汉字 → 数字，逐个都有类型跃变可切
                new SampleCase("gbk_basic", GBK, List.of(
                        new ColumnSpec("机构号", 0, 4, ColumnSpec.Align.LEFT, ' ', null, 0),
                        new ColumnSpec("姓名", 4, 8, ColumnSpec.Align.LEFT, ' ', null, 0),
                        new ColumnSpec("日期", 12, 9, ColumnSpec.Align.LEFT, ' ', null, 0),
                        new ColumnSpec("金额", 21, 12, ColumnSpec.Align.RIGHT, '0', "0.00", 2)),
                        List.of(
                                new Object[] {"0012", "张三", "20260101", new BigDecimal("1234.56")},
                                new Object[] {"0012", "李四", "20260102", new BigDecimal("99.00")},
                                new Object[] {"0012", "王五", "20260103", new BigDecimal("10000.00")})),

                // UTF-8：字母 → 数字 → 字母，靠类型跃变切
                new SampleCase("utf8_types", StandardCharsets.UTF_8, List.of(
                        new ColumnSpec("代码", 0, 6, ColumnSpec.Align.LEFT, ' ', null, 0),
                        new ColumnSpec("数量", 6, 4, ColumnSpec.Align.RIGHT, '0', null, 0),
                        new ColumnSpec("说明", 10, 10, ColumnSpec.Align.LEFT, ' ', null, 0)),
                        List.of(
                                new Object[] {"ABCDEF", "1234", "hi"},
                                new Object[] {"GHIJKL", "5678", "ok"},
                                new Object[] {"MNOPQR", "90", "yes"})),

                // GBK：靠一处空白列分隔
                new SampleCase("gbk_blank_separator", GBK, List.of(
                        new ColumnSpec("机构", 0, 4, ColumnSpec.Align.LEFT, ' ', null, 0),
                        new ColumnSpec("名称", 5, 8, ColumnSpec.Align.LEFT, ' ', null, 0),
                        new ColumnSpec("日期", 13, 8, ColumnSpec.Align.LEFT, ' ', null, 0)),
                        List.of(
                                new Object[] {"0001", "张三", "20260101"},
                                new Object[] {"0002", "李四", "20260201"},
                                new Object[] {"0003", "王五", "20260301"})),

                // UTF-8：纯文本，靠「有内容 → 空格」的边界切
                new SampleCase("utf8_text", StandardCharsets.UTF_8, List.of(
                        new ColumnSpec("姓名", 0, 6, ColumnSpec.Align.LEFT, ' ', null, 0),
                        new ColumnSpec("城市", 6, 10, ColumnSpec.Align.LEFT, ' ', null, 0)),
                        List.of(
                                new Object[] {"Tom", "Beijing"},
                                new Object[] {"Amy", "Shanghai"},
                                new Object[] {"Bob", "Hangzhou"})),

                // GBK：**字母前缀 + 序号**的编号列（OD000001）——「字母↔数字」的类别跃变
                // 发生在**同一列内部**，早期的单一线索算法会从中间劈开，导致布局整体错位。
                new SampleCase("gbk_prefixed_id", GBK, List.of(
                        new ColumnSpec("编号", 0, 8, ColumnSpec.Align.LEFT, ' ', null, 0),
                        new ColumnSpec("姓名", 8, 6, ColumnSpec.Align.LEFT, ' ', null, 0),
                        new ColumnSpec("金额", 14, 10, ColumnSpec.Align.RIGHT, '0', "0.00", 2)),
                        List.of(
                                new Object[] {"OD000001", "张伟明", new BigDecimal("1234.56")},
                                new Object[] {"OD000002", "李娜娜", new BigDecimal("99.00")},
                                new Object[] {"OD000003", "王芳芳", new BigDecimal("10000.00")})));
    }

    @Test
    void wellFormedSamplesInferLayoutExactly(@TempDir Path dir) throws Exception {
        int total = 0;
        int hits = 0;
        for (SampleCase sample : wellFormedCases()) {
            Path file = writeSample(dir, sample);
            FixedLengthInferrer.Inference inference = FixedLengthInferrer.infer(file);
            List<Integer> expected = sample.layout().stream().map(ColumnSpec::at).toList();
            List<Integer> actual = inference.layout().stream().map(ColumnSpec::at).toList();

            total += sample.layout().size();
            hits += matchingStarts(expected, actual);
            assertEquals(expected, actual, "样例 " + sample.name() + " 的列起点应完全推断正确");
            assertEquals(sample.encoding(), inference.encoding(), "样例 " + sample.name() + " 的编码应判对");
        }
        System.out.println("[反推] 规整样例：列起点命中 " + hits + "/" + total
                + "（" + Math.round(100.0 * hits / total) + "%）");
        assertEquals(total, hits, "规整样例应逐列命中（docs/13 §7 的门槛 ≥90%）");
    }

    /**
     * 固有难点：相邻同类数字字段、既无分隔也无类型跃变——行号模型也救不了它，
     * 因为「8 位数字 + 10 位数字」在字节层面没有任何可分界的证据。
     * 只测量、打印并**如实记录为已知限制**。
     */
    @Test
    void documentsKnownHardCaseAdjacentNumericFields(@TempDir Path dir) throws Exception {
        SampleCase hard = new SampleCase("hard_adjacent_numeric", StandardCharsets.UTF_8, List.of(
                new ColumnSpec("卡号", 0, 8, ColumnSpec.Align.RIGHT, '0', null, 0),
                new ColumnSpec("余额", 8, 10, ColumnSpec.Align.RIGHT, '0', "0.00", 2)),
                List.of(
                        new Object[] {"12345678", new BigDecimal("1234.56")},
                        new Object[] {"23456789", new BigDecimal("99.00")},
                        new Object[] {"34567890", new BigDecimal("10000.00")}));

        Path file = writeSample(dir, hard);
        FixedLengthInferrer.Inference inference = FixedLengthInferrer.infer(file);

        List<Integer> expected = List.of(0, 8);
        List<Integer> actual = inference.layout().stream().map(ColumnSpec::at).toList();
        System.out.println("[反推] 难点样例（相邻同类数字字段）：期望列起点 " + expected
                + "，实际 " + actual + " —— 无分隔无类型跃变时无法分界，属已知限制，需人工确认");

        // 至少总宽度要判对（整体不错位）
        assertEquals(18, inference.width(), "整体行宽应判对");
        assertTrue(actual.get(0) == 0, "首列起点应为 0");
    }

    private static int matchingStarts(List<Integer> expected, List<Integer> actual) {
        int hits = 0;
        for (int value : expected) {
            if (actual.contains(value)) {
                hits++;
            }
        }
        return hits;
    }
}
