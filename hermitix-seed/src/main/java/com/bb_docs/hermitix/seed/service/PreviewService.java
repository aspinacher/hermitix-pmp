package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.Engine;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.plugin.builtin.FixedLayout;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 干跑预览：只生成前 N 行、**不落盘**，供人工微调时比对（见 docs/03 §7、docs/12 §8）。
 */
public final class PreviewService {

    /**
     * 预览结果。
     *
     * @param width        定长布局的字节宽度；非定长时为 -1
     * @param columnStarts 各列起始字节偏移（定长时用于画标尺）
     */
    public record Preview(EntityDef entity, OutputDef output, int width,
                          List<Integer> columnStarts, List<String> lines) {
        public Preview {
            columnStarts = List.copyOf(columnStarts);
            lines = List.copyOf(lines);
        }
    }

    private final GeneratorRegistry generators;

    public PreviewService(GeneratorRegistry generators) {
        this.generators = generators;
    }

    /**
     * 字典文件等相对路径的解析基准：**脚本所在目录**（与 {@code RunService} 一致）。
     *
     * <p>不用进程当前目录——那会让同一条命令换个启动位置就失败。
     */
    private static java.nio.file.Path workspaceOf(RunOptions options) {
        if (options.scriptPath() == null || options.scriptPath().isBlank()) {
            return java.nio.file.Path.of(".");
        }
        java.nio.file.Path parent = java.nio.file.Path.of(options.scriptPath())
                .toAbsolutePath().getParent();
        return parent == null ? java.nio.file.Path.of(".") : parent;
    }

    /** 生成实体的行（不落盘）：区间 [from, from+n)，from 默认 0（见 RunOptions）。 */
    public List<RowData> rows(ScriptDef script, EntityDef entity, int n, RunOptions options) {
        Engine engine = new Engine(generators, options.params(), options.seed(),
                script.entities(),
                DictLoader.load(script.dicts(), workspaceOf(options), options.dictCharset()),
                100_000);
        long from = options.fromIndex();
        long limit = Math.min(n, entity.rows() - from);
        List<RowData> rows = new ArrayList<>((int) Math.max(0, limit));
        for (long i = 0; i < limit; i++) {
            long index = from + i;
            rows.add(engine.evalRow(entity, index, index));
        }
        return rows;
    }

    /** 按输出端渲染预览行：定长按布局（字节宽度/填充），其余按分隔符。 */
    public Preview preview(ScriptDef script, EntityDef entity, OutputDef output, int n, RunOptions options) {
        List<RowData> rows = rows(script, entity, n, options);
        Charset cs = charsetOf(output);

        if ("fixed-file".equals(output.sink())) {
            FixedLayout layout = FixedLayout.fromOptions(output.options());
            List<String> lines = new ArrayList<>(rows.size());
            for (RowData row : rows) {
                lines.add(new String(layout.encode(row, cs), cs));
            }
            return new Preview(entity, output, layout.width(), layout.columnStarts(), lines);
        }

        String delimiter = String.valueOf(output.options().getOrDefault("delimiter", ","));
        List<String> lines = new ArrayList<>(rows.size());
        for (RowData row : rows) {
            StringBuilder sb = new StringBuilder();
            boolean first = true;
            for (RowData.NamedValue nv : row.values()) {
                if (!first) {
                    sb.append(delimiter);
                }
                first = false;
                String text = nv.value().asText();
                sb.append(text == null ? "" : text);
            }
            lines.add(sb.toString());
        }
        return new Preview(entity, output, -1, List.of(), lines);
    }

    /** 定长标尺：数字刻度行 + 列起始标记行（见 docs/12 §8）。 */
    public static List<String> ruler(int width, List<Integer> columnStarts) {
        StringBuilder digits = new StringBuilder(width);
        StringBuilder marks = new StringBuilder(width);
        for (int i = 0; i < width; i++) {
            digits.append((char) ('0' + (i % 10)));
            marks.append(columnStarts.contains(i) ? '|' : ' ');
        }
        return List.of(digits.toString(), marks.toString());
    }

    private static Charset charsetOf(OutputDef output) {
        Object encoding = output.options().get("encoding");
        return encoding == null ? StandardCharsets.UTF_8 : Charset.forName(String.valueOf(encoding));
    }
}
