package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.infer.DelimitedInferrer;
import com.bb_docs.hermitix.seed.infer.ExcelInferrer;
import com.bb_docs.hermitix.seed.infer.JsonInferrer;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * **形态比对的总入口**（docs/26 §14 四类样例的判别与分流）：按样例类型选一条比对路，
 * 并负责「哪个实体、哪个输出端」的选择。
 *
 * <p>与 {@link InferService} 同一个理由抽出来：这套判别原先长在
 * {@code Main.DiffCommand} 里——CLI 能用、Web 不能。按分层约定（docs/07 §1），
 * 分流判定必须下沉，表现层只管渲染。Web 的 {@code POST /api/diff} 与 CLI 的
 * {@code hermitix-seed diff} 因此走同一条路，行为不会分叉。
 *
 * <p>三条底层比对服务保持分工不变：定长按**字节偏移**比（{@link DiffService}）、
 * 分隔按**列**比（{@link DelimitedDiffService}）、表格型按**列**比
 * （{@link TableDiffService}）。本类只决定走哪条。
 */
public final class SampleDiffService {

    /** 一条比对对象的结论（行号 / 是否通过 / 问题列表）。 */
    public record LineReport(int lineNo, boolean ok, List<String> problems) {
        public LineReport {
            problems = List.copyOf(problems);
        }
    }

    /**
     * 比对结论（四条路归一后的形状）。
     *
     * @param sampleKind 机读样例类型：fixed / delimited / excel / json
     * @param detail     人类可读的样例特征（`分隔符 ;，无表头` / `4 列，含表头` / 行宽字节数）
     * @param notes      **不参与判定**的提示（表头不一致等，理由见各比对服务）
     */
    public record Report(boolean ok, int compared, String sampleKind, String detail,
                         List<LineReport> lines, List<String> notes) {
        public Report {
            lines = List.copyOf(lines);
            notes = notes == null ? List.of() : List.copyOf(notes);
        }
    }

    /** 表格类输出端（能按列比的那些）。 */
    private static final Set<String> TABLE_SINKS = Set.of("csv", "excel", "json");

    private final GeneratorRegistry generators;

    public SampleDiffService(GeneratorRegistry generators) {
        this.generators = generators;
    }

    /**
     * 比对。
     *
     * @param sample     样例文件
     * @param type       auto（默认）/ fixed / delimited / excel / json（含中文别名）
     * @param script     造数脚本
     * @param entityName 实体名（null = 按输出端自动挑）
     * @param rows       比对行数
     * @param options    运行选项
     */
    public Report diff(Path sample, String type, ScriptDef script, String entityName,
                       int rows, RunOptions options) {
        return switch (kindOf(sample, type)) {
            case DELIMITED -> delimited(sample, script, entityName, rows, options);
            case EXCEL, JSON -> table(kindOf(sample, type), sample, script, entityName, rows, options);
            case FIXED -> fixed(sample, script, entityName, rows, options);
        };
    }

    /** 样例类型：决定走哪条比对路径。 */
    private enum Kind {
        FIXED, DELIMITED, EXCEL, JSON
    }

    /**
     * 判别样例类型。
     *
     * <p>判据复用 {@code DelimitedInferrer}：能解释成**各行列数一致**就是分隔文件。
     * 与 infer auto 的做法一致（先试更具体的那种）；分不出来时按定长走
     * （定长是本工具的老路，且 docs/26 §14.2 已说明等宽样例在两个方向都合法）。
     */
    private static Kind kindOf(Path sample, String type) {
        String t = type == null ? "auto" : type.trim().toLowerCase(Locale.ROOT);
        switch (t) {
            case "delimited", "分隔" -> {
                return Kind.DELIMITED;
            }
            case "fixed", "定长" -> {
                return Kind.FIXED;
            }
            case "excel", "表格" -> {
                return Kind.EXCEL;
            }
            case "json" -> {
                return Kind.JSON;
            }
            default -> {
                // 落到 auto
            }
        }
        if (!t.equals("auto")) {
            throw new IllegalArgumentException(
                    "--type 只能是 auto/fixed/delimited/excel/json，当前：" + type);
        }
        String name = sample.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".xlsx") || name.endsWith(".xls")) {
            return Kind.EXCEL;
        }
        if (name.endsWith(".json")) {
            return Kind.JSON;
        }
        try {
            DelimitedInferrer.infer(sample);
            return Kind.DELIMITED;
        } catch (RuntimeException e) {
            return Kind.FIXED;
        }
    }

    /** 定长路径：按字节偏移比形态（老路）。 */
    private Report fixed(Path sample, ScriptDef def, String entityName, int rows,
                         RunOptions options) {
        EntityDef entity = entityBySink(def, entityName, "fixed-file");
        OutputDef output = outputOf(entity, "fixed-file");
        DiffService.Report report = new DiffService(generators)
                .diff(sample, def, entity, output, rows, options);
        return new Report(report.ok(), report.compared(), "fixed",
                "行宽 " + report.lines().size() + " 行",
                report.lines().stream().map(this::toLine).toList(), List.of());
    }

    /** 分隔路径：按列比形态（CSV/TSV）。 */
    private Report delimited(Path sample, ScriptDef def, String entityName, int rows,
                              RunOptions options) {
        EntityDef entity = entityBySink(def, entityName, "csv");
        OutputDef output = outputOf(entity, "csv");
        DelimitedDiffService.Report report = new DelimitedDiffService(generators)
                .diff(sample, def, entity, output, rows, options);
        String detail = "分隔符 " + describe(report.delimiter())
                + (report.hasHeader() ? "，含表头" : "，无表头");
        return new Report(report.ok(), report.compared(), "delimited", detail,
                report.lines().stream().map(this::toLine).toList(), report.notes());
    }

    /** 表格型样例（Excel / JSON）：按列比形态（docs/26 §14.5）。 */
    private Report table(Kind kind, Path sample, ScriptDef def, String entityName, int rows,
                         RunOptions options) {
        List<List<String>> sampleRows;
        boolean hasHeader;
        if (kind == Kind.EXCEL) {
            ExcelInferrer.SheetData sheet = ExcelInferrer.sheet(sample);
            sampleRows = sheet.rows();
            hasHeader = sheet.hasHeader();
        } else {
            JsonInferrer.Table jsonTable = JsonInferrer.read(sample);
            sampleRows = jsonTable.rows();
            hasHeader = false;
        }
        EntityDef entity = entityByTableSink(def, entityName);
        OutputDef output = tableOutputOf(entity, kind);
        TableDiffService.Report report = new TableDiffService(generators)
                .diff(sampleRows, hasHeader, def, entity, output, rows, options);
        String detail = report.columns() + " 列，"
                + (report.sampleHasHeader() ? "含表头" : "无表头");
        return new Report(report.ok(), report.compared(),
                kind == Kind.EXCEL ? "excel" : "json", detail,
                report.lines().stream().map(this::toLine).toList(), report.notes());
    }

    private LineReport toLine(DiffService.LineReport line) {
        return new LineReport(line.lineNo(), line.ok(), line.problems());
    }

    private LineReport toLine(DelimitedDiffService.LineReport line) {
        return new LineReport(line.lineNo(), line.ok(), line.problems());
    }

    private LineReport toLine(TableDiffService.LineReport line) {
        return new LineReport(line.lineNo(), line.ok(), line.problems());
    }

    /** 定长/分隔路径的实体选择：点名或按输出端挑。 */
    private static EntityDef entityBySink(ScriptDef def, String name, String sink) {
        if (name != null) {
            return def.entities().stream().filter(e -> e.name().equals(name)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("脚本中不存在实体：" + name));
        }
        return def.entities().stream()
                .filter(e -> e.outputs().stream().anyMatch(o -> sink.equals(o.sink())))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "脚本中没有 " + sink + " 输出的实体（可用 -e 指定实体）"));
    }

    /** 表格型路径的实体选择：有任一表格类输出端即可。 */
    private static EntityDef entityByTableSink(ScriptDef def, String name) {
        if (name != null) {
            return def.entities().stream().filter(e -> e.name().equals(name)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("脚本中不存在实体：" + name));
        }
        return def.entities().stream()
                .filter(e -> e.outputs().stream().anyMatch(o -> TABLE_SINKS.contains(o.sink())))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "脚本中没有表格类输出（csv/excel/json）的实体（可用 -e 指定实体）"));
    }

    private static OutputDef outputOf(EntityDef entity, String sink) {
        return entity.outputs().stream()
                .filter(o -> sink.equals(o.sink()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "实体 " + entity.name() + " 没有 " + sink + " 输出，无法比对"));
    }

    /** 选输出端：优先与样例同类型的，其次 csv，再次另一种表格型。 */
    private static OutputDef tableOutputOf(EntityDef entity, Kind kind) {
        List<String> preference = kind == Kind.EXCEL
                ? List.of("excel", "csv", "json")
                : List.of("json", "csv", "excel");
        for (String sink : preference) {
            for (OutputDef output : entity.outputs()) {
                if (sink.equals(output.sink())) {
                    return output;
                }
            }
        }
        throw new IllegalArgumentException("实体 " + entity.name()
                + " 没有表格类输出（csv/excel/json），无法与表格样例比对");
    }

    private static String describe(char delimiter) {
        return delimiter == '\t' ? "\\t" : String.valueOf(delimiter);
    }
}
