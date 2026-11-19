package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.plugin.builtin.FixedLayout;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 预演 vs 样例的形态比对（值可不同，形态须一致）。 */
class DiffServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 8, 14, 30, 5);

    private static List<ColumnSpec> layout() {
        return List.of(
                new ColumnSpec("代码", 0, 4, ColumnSpec.Align.RIGHT, '0', null, 0),
                new ColumnSpec("名称", 4, 8, ColumnSpec.Align.LEFT, ' ', null, 0),
                new ColumnSpec("日期", 12, 8, ColumnSpec.Align.LEFT, ' ', null, 0));
    }

    private static Path writeSample(Path dir) throws Exception {
        FixedLayout fixed = FixedLayout.of(layout());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < 3; i++) {
            RowData row = new RowData("t", i, i, List.of(
                    new RowData.NamedValue("代码", Value.of("000" + (i + 1))),
                    new RowData.NamedValue("名称", Value.of("ABCD")),
                    new RowData.NamedValue("日期", Value.of("2026010" + (i + 1)))));
            out.write(fixed.encode(row, StandardCharsets.UTF_8));
            out.write('\n');
        }
        Path sample = dir.resolve("s.txt");
        Files.write(sample, out.toByteArray());
        return sample;
    }

    private static OutputDef fixedOutput() {
        return new OutputDef("f", "fixed-file", "f.txt", Map.of(
                "encoding", "UTF-8",
                "lineSep", "LF",
                "columns", List.of(
                        Map.of("field", "代码", "at", 0, "len", 4, "align", "right", "pad", "0"),
                        Map.of("field", "名称", "at", 4, "len", 8),
                        Map.of("field", "日期", "at", 12, "len", 8))));
    }

    /** @param nameGenerator 名称列用的生成器：str 与样例形态一致，int 则不一致 */
    private static EntityDef entity(String nameGenerator) {
        return new EntityDef("t", 3, List.of(
                new FieldDef("代码", "int", Map.of("min", 0, "max", 9999)),
                new FieldDef("名称", nameGenerator, Map.of("minLen", 4, "maxLen", 4)),
                new FieldDef("日期", "date", Map.of("format", "yyyyMMdd"))),
                List.of(fixedOutput()));
    }

    private static DiffService.Report diff(Path dir, EntityDef entity) throws Exception {
        ScriptDef script = new ScriptDef("t", List.of(entity));
        return new DiffService(DefaultPlugins.generators())
                .diff(writeSample(dir), script, entity, entity.outputs().get(0), 3,
                        new RunOptions(Map.of(), 1L, Path.of("."), null, NOW));
    }

    @Test
    void passesWhenShapesMatch(@TempDir Path dir) throws Exception {
        DiffService.Report report = diff(dir, entity("str"));
        assertTrue(report.ok(), () -> report.lines().toString());
        assertEquals(3, report.compared());
    }

    @Test
    void failsWhenShapeDiffers(@TempDir Path dir) throws Exception {
        // 名称列改用 int 生成 → 样例是字母、预演是数字 → 形态不符
        DiffService.Report report = diff(dir, entity("int"));
        assertFalse(report.ok(), "形态不符应报不通过");
        assertTrue(report.lines().get(0).problems().get(0).contains("名称"),
                () -> report.lines().get(0).problems().toString());
    }

    /**
     * 样例带**表头**时，diff 会拿表头与产物首行（数据行）比，必然不符。
     *
     * <p>这不是缺陷，是 `diff` 的定义：它比对「第 n 行」的形态，不知道也不假设
     * 样例有表头（`CsvSink` 的 `header` 默认还是 false）。但我 2026-11-10 正是因此
     * 误判过「diff 对 CSV 样例静默全行误报」，白写了一版防线又回退——
     * 记在这里，免得下一个人照着我的老路再走一遍（见 docs/26 §14.1）。
     */
    @Test
    void sampleWithHeaderLineMismatchesDataRow(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("with-header.txt");
        // 表头行 + 1 行数据（SampleReader 至少要 2 行），两行同宽但内容形态不同
        FixedLayout fixed = FixedLayout.of(layout());
        RowData header = new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("代码", Value.of("ABC")),
                new RowData.NamedValue("名称", Value.of("ABCD")),
                new RowData.NamedValue("日期", Value.of("20260101"))));
        RowData data = new RowData("t", 1, 1, List.of(
                new RowData.NamedValue("代码", Value.of("0002")),
                new RowData.NamedValue("名称", Value.of("ABCD")),
                new RowData.NamedValue("日期", Value.of("20260102"))));
        byte[] headerBytes = fixed.encode(header, StandardCharsets.UTF_8);
        byte[] dataBytes = fixed.encode(data, StandardCharsets.UTF_8);
        // encode() 不带换行，得自己补（与 writeSample 同一做法），否则 SampleReader
        // 只会看到 1 个物理行并直接拒「至少需要 2 行」
        byte[] joined = new byte[headerBytes.length + 1 + dataBytes.length + 1];
        System.arraycopy(headerBytes, 0, joined, 0, headerBytes.length);
        joined[headerBytes.length] = '\n';
        System.arraycopy(dataBytes, 0, joined, headerBytes.length + 1, dataBytes.length);
        joined[joined.length - 1] = '\n';
        Files.write(sample, joined);

        EntityDef entity = entity("str");
        ScriptDef script = new ScriptDef("t", List.of(entity));
        DiffService.Report report = new DiffService(DefaultPlugins.generators())
                .diff(sample, script, entity, entity.outputs().get(0), 1,
                        new RunOptions(Map.of(), 1L, Path.of("."), null, NOW));

        assertFalse(report.ok(), "表头行（字母）与数据行（数字）形态不同，应报不通过");
        assertTrue(report.lines().get(0).problems().get(0).contains("代码"),
                () -> report.lines().get(0).problems().toString());
    }
}
