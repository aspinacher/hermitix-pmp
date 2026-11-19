package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.ArrayList;
import java.util.List;

/**
 * 表格型样例（Excel / JSON）的**列形态比对**（docs/26 §14.5）。
 *
 * <p>与 {@link DelimitedDiffService} 平行的一条路：分隔文件的形态是「按分隔符解析出的列」，
 * 表格型样例的形态是「按行读出的格子」——两者最终都比的是「第几列、每列什么字符类别」。
 *
 * <p>形态口径与前两条路一致（{@link ColumnShape}：空 / 纯数字 / 含高位字节 / 混合），
 * 免得「定长通过、分隔不通过、表格又不通过」让人怀疑工具坏了。
 *
 * <p>比对的是**预演的字段值**（{@link RowData}），不是渲染后的文本——
 * 渲染是给人看的，它不做输出端的转义与表头（docs/28 §54 的教训）。
 */
public final class TableDiffService {

    public record LineReport(int lineNo, boolean ok, List<String> problems) {
        public LineReport {
            problems = List.copyOf(problems);
        }
    }

    /**
     * 比对结论。
     *
     * @param columns         样例的列数
     * @param sampleHasHeader 样例首行是不是表头
     * @param outputHasHeader 脚本输出端是否写表头
     * @param notes           **不参与判定**的提示：两边表头不一致时产物首行形态与样例不同
     */
    public record Report(boolean ok, int compared, List<LineReport> lines, int columns,
                         boolean sampleHasHeader, boolean outputHasHeader, List<String> notes) {
        public Report {
            lines = List.copyOf(lines);
            notes = List.copyOf(notes);
        }
    }

    private final GeneratorRegistry generators;

    public TableDiffService(GeneratorRegistry generators) {
        this.generators = generators;
    }

    /**
     * 比对表格样例与预演输出。
     *
     * @param sampleRows      样例行（**含表头行**，若样例有表头）
     * @param sampleHasHeader 样例首行是不是表头
     * @param script          造数脚本
     * @param entity          实体
     * @param output          输出端（表格类：csv / excel / json）
     * @param n               比对行数
     * @param options         运行选项（种子/编码）
     */
    public Report diff(List<List<String>> sampleRows, boolean sampleHasHeader,
                       ScriptDef script, EntityDef entity, OutputDef output,
                       int n, RunOptions options) {
        if (sampleRows.isEmpty()) {
            throw new IllegalArgumentException("样例为空");
        }
        int start = sampleHasHeader ? 1 : 0;
        if (sampleRows.size() <= start) {
            throw new IllegalArgumentException("样例只有表头，没有数据行");
        }
        List<List<String>> dataRows = sampleRows.subList(start, sampleRows.size());

        List<String[]> previewRows = previewRows(script, entity, output, n, options);

        int columns = sampleRows.get(0).size();
        int count = Math.min(Math.min(dataRows.size(), previewRows.size()), n);
        List<LineReport> reports = new ArrayList<>(count);
        boolean ok = true;

        for (int i = 0; i < count; i++) {
            List<String> sampleRow = dataRows.get(i);
            String[] previewRow = previewRows.get(i);
            List<String> problems = new ArrayList<>();

            if (sampleRow.size() != previewRow.length) {
                problems.add("列数不同：样例 " + sampleRow.size() + " 列，预演 "
                        + previewRow.length + " 列");
            } else {
                for (int c = 0; c < sampleRow.size(); c++) {
                    if (ColumnShape.of(sampleRow.get(c)) != ColumnShape.of(previewRow[c])) {
                        problems.add("第 " + (c + 1) + " 列形态不符：样例「"
                                + abbreviate(sampleRow.get(c)) + "」预演「"
                                + abbreviate(previewRow[c]) + "」");
                    }
                }
            }
            boolean lineOk = problems.isEmpty();
            ok &= lineOk;
            reports.add(new LineReport(i + 1, lineOk, problems));
        }

        // 表头差异：产物首行是不是字段名。两边不一致是**形态差异**，
        // 但样例侧的首行判别是启发式的（可能把数据行误认成表头），
        // 故只提示、不判失败——拿一个可能误判的信号去否掉一次本来正确的比对更糟。
        boolean outputHasHeader = outputHasHeader(output);
        List<String> notes = new ArrayList<>();
        if (outputHasHeader != sampleHasHeader) {
            notes.add(outputHasHeader
                    ? "脚本的 " + output.sink() + " 输出带表头，样例没有表头——产物首行会是字段名"
                    : "样例首行被识别为表头，脚本的 " + output.sink() + " 输出没有表头——产物不会有字段名行");
        }
        return new Report(ok, count, reports, columns, sampleHasHeader, outputHasHeader, notes);
    }

    /**
     * 预演行：按**字段**取值，不渲染成文本再拆回来。
     *
     * <p>json 输出端的 {@code fields} 参数能挑参与输出的字段，且**顺序按它给的来**
     * （见 {@code JsonSink.write}）——预演要照着来，否则列数/列序都对不上。
     */
    private List<String[]> previewRows(ScriptDef script, EntityDef entity, OutputDef output,
                                       int n, RunOptions options) {
        List<String> selected = selectedFields(output);
        List<String[]> rows = new ArrayList<>();
        for (RowData row : new PreviewService(generators).rows(script, entity, n, options)) {
            List<String> cells = new ArrayList<>();
            if (selected == null) {
                for (RowData.NamedValue nv : row.values()) {
                    cells.add(textOf(nv.value()));
                }
            } else {
                for (String field : selected) {
                    cells.add(textOf(row.value(field)));
                }
            }
            rows.add(cells.toArray(new String[0]));
        }
        return rows;
    }

    /** json 输出端参与输出的字段（按输出端的顺序）；没有该参数则返回 null（= 全部）。 */
    private static List<String> selectedFields(OutputDef output) {
        if (!"json".equals(output.sink())) {
            return null;
        }
        Object raw = output.options().get("fields");
        if (raw instanceof List<?> list && !list.isEmpty()) {
            return list.stream().map(String::valueOf).toList();
        }
        return null;
    }

    private static String textOf(Value value) {
        return value == null ? "" : value.asText();
    }

    /**
     * 输出端是否写表头行。
     *
     * <ul>
     *   <li>csv：{@code header} 参数，默认**否**（与 CsvSink 一致）；</li>
     *   <li>excel：{@code header} 参数，默认**是**（与 ExcelSink 一致）；</li>
     *   <li>其它（json 等）：没有表头行——json 的键是字段名，不是首行。</li>
     * </ul>
     */
    private static boolean outputHasHeader(OutputDef output) {
        return switch (output.sink()) {
            case "csv" -> Boolean.parseBoolean(String.valueOf(output.options().get("header")));
            case "excel" -> !Boolean.FALSE.equals(output.options().get("header"));
            default -> false;
        };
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
