package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.infer.ColumnGuess;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 定长样例反推：用已知布局生成样例，再反推回来看能否还原（自校验）。 */
class InferTest {

    private static final Charset GBK = Charset.forName("GBK");

    private static final List<ColumnSpec> LAYOUT = List.of(
            new ColumnSpec("机构号", 0, 4, ColumnSpec.Align.LEFT, ' ', null, 0),
            new ColumnSpec("姓名", 4, 8, ColumnSpec.Align.LEFT, ' ', null, 0),
            new ColumnSpec("日期", 12, 9, ColumnSpec.Align.LEFT, ' ', null, 0),
            new ColumnSpec("金额", 21, 12, ColumnSpec.Align.RIGHT, '0', "0.00", 2));

    private static Path writeSample(Path dir) throws Exception {
        FixedLayout fixed = FixedLayout.of(LAYOUT);
        List<String> names = List.of("张三", "李四", "王五");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < names.size(); i++) {
            RowData row = new RowData("t", i, i, List.of(
                    new RowData.NamedValue("机构号", Value.of("0012")),
                    new RowData.NamedValue("姓名", Value.of(names.get(i))),
                    new RowData.NamedValue("日期", Value.of("2026010" + (i + 1))),
                    new RowData.NamedValue("金额", Value.ofDecimal(new BigDecimal(100 + i)))));
            out.write(fixed.encode(row, GBK));
            out.write('\n');
        }
        Path sample = dir.resolve("样例.txt");
        Files.write(sample, out.toByteArray());
        return sample;
    }

    @Test
    void infersEncodingWidthAndColumns(@TempDir Path dir) throws Exception {
        FixedLengthInferrer.Inference inference = FixedLengthInferrer.infer(writeSample(dir));

        assertEquals(GBK, inference.encoding(), "应探测出 GBK");
        assertEquals(33, inference.width(), "行宽应为 33 字节");

        List<ColumnSpec> layout = inference.layout();
        assertEquals(List.of(0, 4, 12, 21), layout.stream().map(ColumnSpec::at).toList(), "列起点");
        assertEquals(List.of(4, 8, 9, 12), layout.stream().map(ColumnSpec::len).toList(), "列宽");

        ColumnSpec amount = layout.get(3);
        assertEquals(ColumnSpec.Align.RIGHT, amount.align(), "金额应判为右对齐");
        assertEquals('0', amount.pad(), "金额应判为补 0");
    }

    @Test
    void guessesSemanticsAndGenerators(@TempDir Path dir) throws Exception {
        FixedLengthInferrer.Inference inference = FixedLengthInferrer.infer(writeSample(dir));
        List<ColumnGuess> columns = inference.columns();

        assertEquals("日期", columns.get(2).semantic(), "第 3 列应是日期");
        assertEquals("date", columns.get(2).generator(), "日期应建议 date 生成器");
        assertEquals("文本", columns.get(1).semantic(), "第 2 列应是文本");
        assertEquals("数字", columns.get(3).semantic(), "第 4 列应是数字");
        assertEquals("int", columns.get(3).generator(), "数字应建议 int 生成器");
        assertTrue(columns.get(2).confidence() >= 0.6, "日期置信度应较高");
    }

    @Test
    void inferredLayoutReproducesSample(@TempDir Path dir) throws Exception {
        Path sample = writeSample(dir);
        FixedLengthInferrer.Inference inference = FixedLengthInferrer.infer(sample);

        // 用反推出的布局重新编码样例自身各行，应能逐字节还原
        FixedLayout inferred = FixedLayout.of(inference.layout());
        List<ColumnSpec> layout = inference.layout();
        List<String> lines = Files.readAllLines(sample, GBK);
        for (int i = 0; i < lines.size(); i++) {
            RowData row = new RowData("t", i, i, valuesOf(lines.get(i), layout));
            assertEquals(lines.get(i), new String(inferred.encode(row, GBK), GBK),
                    "第 " + (i + 1) + " 行应能按反推布局还原");
        }
    }

    /** 按反推的列切分原始行，得到各列的“原值”（去填充后）。 */
    private static List<RowData.NamedValue> valuesOf(String line, List<ColumnSpec> layout) {
        byte[] bytes = line.getBytes(GBK);
        return layout.stream().map(c -> {
            int at = c.at();
            int len = Math.min(c.len(), bytes.length - at);
            String cell = new String(bytes, at, len, GBK);
            String trimmed = c.align() == ColumnSpec.Align.RIGHT ? cell.replaceAll("^0+", "") : cell.stripTrailing();
            if (trimmed.isEmpty()) {
                trimmed = c.align() == ColumnSpec.Align.RIGHT ? "0" : "";
            }
            return new RowData.NamedValue(c.field(), Value.of(trimmed));
        }).toList();
    }
}
