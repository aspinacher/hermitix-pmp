package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.infer.SampleReader;
import com.bb_docs.hermitix.seed.plugin.builtin.Columns;
import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 预演输出与样例的**形态比对**（见 docs/03 §7）：造数本就该产出不同的值，所以不比具体值，
 * 而是逐列比对「**字节形态**」——每个字节位置的字符类别（空格 / 数字 / ASCII 其它 / 高位字节）
 * 是否一致。值不同但形态一致视为通过；形态不符（格式/填充/宽度/类型错）才报错。
 */
public final class DiffService {

    public record LineReport(int lineNo, boolean ok, List<String> problems) {
        public LineReport {
            problems = List.copyOf(problems);
        }
    }

    public record Report(boolean ok, int compared, List<LineReport> lines) {
        public Report {
            lines = List.copyOf(lines);
        }
    }

    private final GeneratorRegistry generators;

    public DiffService(GeneratorRegistry generators) {
        this.generators = generators;
    }

    public Report diff(Path sampleFile, ScriptDef script, EntityDef entity, OutputDef output,
                       int n, RunOptions options) {
        SampleReader.Sample sample = SampleReader.read(sampleFile);
        Charset cs = sample.encoding();
        List<ColumnSpec> columns = Columns.parse(output.options().get("columns"));
        PreviewService.Preview preview = new PreviewService(generators)
                .preview(script, entity, output, n, options);

        List<byte[]> sampleLines = sample.rawLines();
        int count = Math.min(Math.min(sampleLines.size(), preview.lines().size()), n);
        List<LineReport> reports = new ArrayList<>(count);
        boolean ok = true;

        for (int i = 0; i < count; i++) {
            byte[] sampleBytes = sampleLines.get(i);
            byte[] previewBytes = preview.lines().get(i).getBytes(cs);
            List<String> problems = new ArrayList<>();

            if (sampleBytes.length != previewBytes.length) {
                problems.add("行宽不同：样例 " + sampleBytes.length + " 字节，预演 "
                        + previewBytes.length + " 字节");
            } else {
                for (int c = 0; c < columns.size(); c++) {
                    ColumnSpec column = columns.get(c);
                    if (!sameShape(sampleBytes, previewBytes, column.at(), column.len())) {
                        problems.add("第 " + (c + 1) + " 列「" + column.field() + "」形态不符");
                    }
                }
            }
            boolean lineOk = problems.isEmpty();
            ok &= lineOk;
            reports.add(new LineReport(i + 1, lineOk, problems));
        }
        return new Report(ok, count, reports);
    }

    private static boolean sameShape(byte[] a, byte[] b, int at, int len) {
        return kind(a, at, len) == kind(b, at, len);
    }

    private static final int NONE = 0;
    private static final int DIGITS = 1;
    private static final int HIGH = 2;
    private static final int MIXED = 3;

    /**
     * 整列形态：空 / 纯数字 / 含高位字节（多字节字符）/ 混合。
     * 按整列判定而非逐字节，避免「文本列里恰好有数字」被误判（str 生成器的字母表含数字）。
     */
    private static int kind(byte[] line, int at, int len) {
        int end = Math.min(at + len, line.length);
        boolean anyNonSpace = false;
        boolean allDigits = true;
        boolean anyHigh = false;
        for (int i = at; i < end; i++) {
            int v = line[i] & 0xFF;
            if (v == 0x20) {
                continue;
            }
            anyNonSpace = true;
            if (v >= 0x80) {
                anyHigh = true;
                allDigits = false;
            } else if (v < '0' || v > '9') {
                allDigits = false;
            }
        }
        if (!anyNonSpace) {
            return NONE;
        }
        if (anyHigh) {
            return HIGH;
        }
        return allDigits ? DIGITS : MIXED;
    }
}
