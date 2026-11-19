package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.infer.DelimitedInferrer;
import com.bb_docs.hermitix.seed.infer.TextReader;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 分隔文件（CSV/TSV）的**列形态比对**（docs/26 §14 选项 A）：与
 * {@link DiffService}（定长、按**字节偏移**比）平行的一条路——分隔文件的形态
 * 是**列**（第几列、每列什么字符类别），不是字节位置。
 *
 * <p>为什么必须另写一套（§14 已论证）：定长按字节切列，分隔要按分隔符**解析**
 * ——引号内换行/多行单元格会让「一条记录」横跨多行，物理行数都不等于记录数。
 *
 * <p>复用的既有能力（§14 复核结论）：记录切分 {@link TextReader#csvRecords}、
 * 分隔符与表头探测 {@link DelimitedInferrer}、编码探测 {@link TextReader#readRaw}。
 * 新增的只是「按列下标逐列比形态」这一层适配。
 *
 * <p>形态定义沿用 {@link DiffService} 的四类（空 / 纯数字 / 含高位字节 / 混合），
 * 保证两条路的判定口径一致——否则「定长通过、分隔不通过」会让人怀疑工具坏了。
 */
public final class DelimitedDiffService {

    public record LineReport(int lineNo, boolean ok, List<String> problems) {
        public LineReport {
            problems = List.copyOf(problems);
        }
    }

    /**
     * 比对结论。
     *
     * @param hasHeader       样例首行是不是表头（按**样例自身**判别）
     * @param outputHasHeader 脚本输出端是否写表头（csv 的 {@code header} 选项）
     * @param notes           **不参与判定**的提示：两边表头不一致时，产物首行形态与样例不同
     */
    public record Report(boolean ok, int compared, List<LineReport> lines, char delimiter,
                         boolean hasHeader, boolean outputHasHeader, List<String> notes) {
        public Report {
            lines = List.copyOf(lines);
            notes = List.copyOf(notes);
        }
    }

    private final GeneratorRegistry generators;

    public DelimitedDiffService(GeneratorRegistry generators) {
        this.generators = generators;
    }

    /**
     * 比对分隔样例与预演输出。
     *
     * @param sampleFile 分隔样例（CSV/TSV）
     * @param script     造数脚本
     * @param entity     实体
     * @param output     输出端（须为 csv 之类分隔输出）
     * @param n          比对行数
     * @param options    运行选项（种子/编码）
     */
    public Report diff(Path sampleFile, ScriptDef script, EntityDef entity, OutputDef output,
                       int n, RunOptions options) {
        TextReader.Raw raw = TextReader.readRaw(sampleFile);
        List<String> records = TextReader.csvRecords(raw.text());
        if (records.isEmpty()) {
            throw new IllegalArgumentException("样例为空");
        }
        DelimitedInferrer.Inference inference = DelimitedInferrer.infer(sampleFile);
        boolean hasHeader = inference.hasHeader();

        // **分隔符以脚本输出端为准**（CsvSink 的 delimiter 参数），而不是样例探测值：
        // 预演输出按脚本的分隔符生成，用样例的分隔符拆预演内容会拆错列数。
        // 两者不一致 → 明确报错（而不是报一串「列数不同」让人猜）。
        char delimiter = delimiterOf(output);
        if (delimiter != inference.delimiter()) {
            throw new IllegalArgumentException(
                    "样例的分隔符（" + describe(inference.delimiter()) + "）与脚本输出端的（"
                            + describe(delimiter) + "）不一致——请让脚本的 csv 输出配相同的 delimiter");
        }

        List<String[]> sampleRows = new ArrayList<>(records.size());
        for (String record : records) {
            sampleRows.add(split(record, delimiter));
        }
        // 表头行不参与比对（它不是数据行）
        int start = hasHeader ? 1 : 0;

        // 预演值按**字段**取，不把渲染后的文本再按分隔符拆一遍。
        // 拆文本会错：值里含分隔符时，真实产物是 {@code C0001,"100,00"}（CsvSink 会转义），
        // 而预演渲染是**未转义**的 {@code C0001,100,00}——再拆就多切出一列，
        // 于是比对报「列数不同：样例 2 列，预演 3 列」，把**本来就对**的产物判成不符。
        // 2026-11-14 实测（见 docs/28 §54）。
        List<String[]> previewRows = new ArrayList<>();
        for (RowData row : new PreviewService(generators).rows(script, entity, n, options)) {
            String[] cells = new String[row.values().size()];
            for (int i = 0; i < cells.length; i++) {
                Value value = row.values().get(i).value();
                cells[i] = value == null ? "" : value.asText();
            }
            previewRows.add(cells);
        }

        int sampleCount = Math.max(0, sampleRows.size() - start);
        int count = Math.min(Math.min(sampleCount, previewRows.size()), n);
        List<LineReport> reports = new ArrayList<>(count);
        boolean ok = true;

        for (int i = 0; i < count; i++) {
            String[] sampleRow = sampleRows.get(start + i);
            String[] previewRow = previewRows.get(i);
            List<String> problems = new ArrayList<>();

            if (sampleRow.length != previewRow.length) {
                problems.add("列数不同：样例 " + sampleRow.length + " 列，预演 "
                        + previewRow.length + " 列");
            } else {
                for (int c = 0; c < sampleRow.length; c++) {
                    if (ColumnShape.of(sampleRow[c]) != ColumnShape.of(previewRow[c])) {
                        problems.add("第 " + (c + 1) + " 列形态不符：样例「"
                                + abbreviate(sampleRow[c]) + "」预演「"
                                + abbreviate(previewRow[c]) + "」");
                    }
                }
            }
            boolean lineOk = problems.isEmpty();
            ok &= lineOk;
            reports.add(new LineReport(i + 1, lineOk, problems));
        }
        // 脚本输出端是否写表头（csv 的 header 选项，默认否）：产物首行是不是字段名，
        // 样例与脚本两边可能不一致——那是**形态差异**。但样例侧的首行判别是启发式的
        // （可能把数据行误认成表头），故只**提示**、不判失败：宁可让人看见一句提醒，
        // 也不要拿一个可能误判的信号去否掉一次本来正确的比对。
        boolean outputHasHeader =
                Boolean.parseBoolean(String.valueOf(output.options().get("header")));
        List<String> notes = new ArrayList<>();
        if (outputHasHeader && !hasHeader) {
            notes.add("脚本的 csv 输出带表头（header: true），样例没有表头——产物首行会是字段名");
        } else if (!outputHasHeader && hasHeader) {
            notes.add("样例首行被识别为表头，脚本输出没有表头——产物不会有字段名行");
        }
        return new Report(ok, count, reports, delimiter, hasHeader, outputHasHeader, notes);
    }

    /** 脚本输出端的分隔符（CsvSink 的 delimiter 参数，默认逗号）。 */
    private static char delimiterOf(OutputDef output) {
        Object raw = output.options().get("delimiter");
        if (raw == null) {
            return ',';
        }
        String text = String.valueOf(raw);
        if (text.equals("\\t")) {
            return '\t';
        }
        return text.isEmpty() ? ',' : text.charAt(0);
    }

    private static String describe(char delimiter) {
        return delimiter == '\t' ? "\\t" : String.valueOf(delimiter);
    }

    /** 按分隔符拆列（引号内的分隔符不算——RFC 4180）。 */
    private static String[] split(String record, char delimiter) {
        List<String> cells = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < record.length(); i++) {
            char c = record.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < record.length() && record.charAt(i + 1) == '"') {
                        current.append('"');   // "" 转义成一个引号
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == delimiter) {
                cells.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        cells.add(current.toString());
        return cells.toArray(new String[0]);
    }

    /** 报错里的单元格摘录（别把整行长文本塞进一行输出）。 */
    private static String abbreviate(String cell) {
        if (cell == null) {
            return "";
        }
        String trimmed = cell.length() > 20 ? cell.substring(0, 20) + "…" : cell;
        return trimmed.isBlank() ? "(空)" : trimmed;
    }
}
