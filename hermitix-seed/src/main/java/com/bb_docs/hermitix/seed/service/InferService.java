package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.infer.ColumnGuess;
import com.bb_docs.hermitix.seed.infer.DbInferrer;
import com.bb_docs.hermitix.seed.infer.DelimitedInferrer;
import com.bb_docs.hermitix.seed.infer.DraftScript;
import com.bb_docs.hermitix.seed.infer.ExcelInferrer;
import com.bb_docs.hermitix.seed.infer.FixedLengthInferrer;
import com.bb_docs.hermitix.seed.infer.JsonInferrer;
import com.bb_docs.hermitix.seed.infer.TableColumn;
import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

/**
 * 样例反推的**应用服务层入口**（docs/07 §1 的 {@code InferService}）：三端共用同一份判定。
 *
 * <p>为什么抽出来：这套判别原先长在 {@code Main.InferCommand} 里——CLI 能用、Web 不能。
 * 按本项目分层约定（docs/07 §1「服务层是唯一入口」），反推的**判定**必须下沉，
 * 表现层只管渲染与交互。Web 的 {@code POST /api/infer} 与 CLI 的
 * {@code hermitix-seed infer} 因此走同一条路，行为不会分叉。
 *
 * <p>另一个收益：**格式歧义的注入顺序不再有陷阱**。原先歧义注要「在草稿写盘前」
 * 算出来（见 {@code Main.InferCommand#fixed} 的注释——第一版把歧义记在字段里、
 * 由 autoDetect 事后填，结果盘都写完了字段还是 null）。这里 draft 是返回值的
 * 一个字段，歧义注在拼 draft 时就写进去，**顺序天然正确**。
 */
public final class InferService {

    /**
     * 一列的统一视图。
     *
     * <p>{@code at/len/align/pad} 只有定长反推有值（其余类型按字段顺序输出，
     * 没有物理位置概念）；{@code note} 是「待人工确认」备注。
     */
    public record Column(String name, String semantic, double confidence, String generator,
                         String params, String note,
                         Integer at, Integer len, String align, String pad) {
        public Column {
            params = params == null ? "" : params;
            note = note == null ? "" : note;
        }

        /** 是否需要人工确认（低置信度或带备注）。 */
        public boolean needsReview() {
            return confidence < 0.6 || !note.isBlank();
        }
    }

    /**
     * 反推结论。
     *
     * @param kind        人类可读类型（定长文件 / 分隔文件 / Excel / JSON / 数据库表 …）
     * @param sampleType  机读类型键（fixed / delimited / excel / json / db）
     * @param draft       草稿脚本文本（auto 判别发现格式歧义时**已含歧义注**）
     * @param notes       全局提示（DB 的可空列、未知类型；auto 的格式歧义也在这里）
     */
    public record Result(String kind, String sampleType, boolean hasHeader, String encoding,
                         Integer width, String delimiter, String primaryKey,
                         List<String> foreignKeys, List<Column> columns,
                         List<String> notes, String draft) {
        public Result {
            foreignKeys = foreignKeys == null ? List.of() : List.copyOf(foreignKeys);
            columns = List.copyOf(columns);
            notes = notes == null ? List.of() : List.copyOf(notes);
        }

        /** 待人工确认的列（{@link Column#needsReview()}）。 */
        public List<Column> reviewColumns() {
            return columns.stream().filter(Column::needsReview).toList();
        }
    }

    private InferService() {
    }

    /** 类型键的合法值（auto 也接受，走自动判别）。 */
    public static final List<String> FILE_TYPES = List.of("auto", "fixed", "delimited", "excel", "json");

    /**
     * 反推**文件型**样例。
     *
     * @param sample 样例文件
     * @param type   auto（默认）/ fixed / delimited / excel / json；
     *               也接受中文别名（定长 / 分隔）
     */
    public static Result inferFile(Path sample, String type) {
        String kind = normalize(type);
        return switch (kind) {
            case "fixed" -> fixed(sample, false);
            case "delimited" -> delimited(sample);
            case "excel" -> excel(sample);
            case "json" -> json(sample);
            default -> auto(sample);
        };
    }

    /**
     * 反推**数据库表**。
     *
     * <p>单独一个入口而不是塞进 {@link #inferFile}：它要的是连接串与凭据，
     * 与文件根本不是一种输入。Web 端**刻意不暴露**这一条
     * （等于让浏览器连任意数据库，见 docs/18 §10 安全）；只有 CLI 提供。
     */
    public static Result inferDb(Connection connection, String table) {
        DbInferrer.Inference inference = DbInferrer.infer(connection, table);
        List<Column> columns = new ArrayList<>();
        for (TableColumn column : inference.columns()) {
            columns.add(new Column(column.name(), column.semantic(), column.confidence(),
                    column.generator(), column.params(), "", null, null, null, null));
        }
        List<String> notes = new ArrayList<>(inference.notes());
        for (Column column : columns) {
            if (column.needsReview()) {
                notes.add("字段 " + column.name() + " 置信度 " + column.confidence()
                        + "，建议人工确认");
            }
        }
        return new Result("数据库表 " + table, "db", false, null, null, null,
                inference.primaryKey(), inference.foreignKeys(), columns, notes,
                DraftScript.db(inference.columns(), table));
    }

    private static String normalize(String type) {
        String t = type == null ? "auto" : type.trim().toLowerCase(java.util.Locale.ROOT);
        return switch (t) {
            case "定长" -> "fixed";
            case "分隔" -> "delimited";
            case "auto", "fixed", "delimited", "excel", "json" -> t;
            default -> throw new IllegalArgumentException(
                    "--type 只能是 auto/fixed/delimited/excel/json，当前：" + type);
        };
    }

    /**
     * 自动判别：**先按定长解释**，定长走不通才转分隔。
     *
     * <p>刻意不反转优先级：定长文件里含一致性逗号时，分隔解释同样成立，
     * 两个方向都会错（docs/26 §14 已论证）。所以保留定长优先，只把
     * 「分隔也能解释」这个事实一并告知——stdout 一句 + 草稿里一段注。
     */
    private static Result auto(Path sample) {
        // **先看扩展名**：Excel/JSON 是结构化格式，不能被当定长解释
        // （定长会把整个 JSON 当成一行字节）。这条原先只在 CLI 的 auto 分支里，
        // 抽服务时一并搬过来——两边行为必须一致。
        String name = sample.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".xlsx") || name.endsWith(".xls")) {
            return excel(sample);
        }
        if (name.endsWith(".json")) {
            return json(sample);
        }
        try {
            Result fixed = fixed(sample, true);
            DelimitedInferrer.Inference delimited = tryDelimited(sample);
            if (delimited != null) {
                String note = "注意：该样例按「分隔文件（分隔符 " + describe(delimited.delimiter())
                        + "，" + delimited.columns().size() + " 列）」也能解释；"
                        + "若它本是 CSV/TSV，请加 --type delimited 重试";
                List<String> notes = new ArrayList<>(fixed.notes());
                notes.add(note);
                return new Result(fixed.kind(), fixed.sampleType(), fixed.hasHeader(),
                        fixed.encoding(), fixed.width(), fixed.delimiter(), fixed.primaryKey(),
                        fixed.foreignKeys(), fixed.columns(), notes,
                        DraftScript.annotateAmbiguity(fixed.draft(),
                                delimited.delimiter(), delimited.columns().size()));
            }
            return fixed;
        } catch (IllegalArgumentException e) {
            return delimited(sample);
        }
    }

    /**
     * 试试按分隔解释；解释不了返回 {@code null}（那是纯粹的定长文件）。
     *
     * <p>只在 auto 判别里用：显式 {@code fixed} 的用户已经表态「这就是定长」，
     * 不该再被一句「也可能是 CSV」打扰。
     */
    private static DelimitedInferrer.Inference tryDelimited(Path sample) {
        try {
            return DelimitedInferrer.infer(sample);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Result fixed(Path sample, boolean withAmbiguity) {
        FixedLengthInferrer.Inference inference = FixedLengthInferrer.infer(sample);
        List<Column> columns = new ArrayList<>();
        for (ColumnGuess guess : inference.columns()) {
            ColumnSpec c = guess.column();
            columns.add(new Column(c.field(), guess.semantic(), guess.confidence(),
                    guess.generator(), guess.params(), guess.note(),
                    c.at(), c.len(),
                    c.align() == ColumnSpec.Align.RIGHT ? "right" : "left", String.valueOf(c.pad())));
        }
        List<String> notes = new ArrayList<>();
        for (Column column : columns) {
            if (column.needsReview()) {
                notes.add("字段 " + column.name() + " 置信度 " + column.confidence()
                        + "，建议人工确认" + (column.note().isBlank() ? "" : "：" + column.note()));
            }
        }
        return new Result("定长文件", "fixed", false, inference.encoding().name(),
                inference.width(), null, null, null, columns, notes,
                DraftScript.draft(inference));
    }

    private static Result delimited(Path sample) {
        DelimitedInferrer.Inference inference = DelimitedInferrer.infer(sample);
        return tableResult("分隔文件", "delimited", inference.encoding().name(),
                String.valueOf(inference.delimiter()), inference.hasHeader(),
                inference.columns(), DraftScript.delimited(inference));
    }

    private static Result excel(Path sample) {
        ExcelInferrer.Inference inference = ExcelInferrer.infer(sample);
        return tableResult("Excel", "excel", null, null, inference.hasHeader(),
                inference.columns(), DraftScript.excel(inference.columns()));
    }

    private static Result json(Path sample) {
        JsonInferrer.Inference inference = JsonInferrer.infer(sample);
        return tableResult("JSON", "json", null, null, false,
                inference.columns(), DraftScript.json(inference.columns()));
    }

    private static Result tableResult(String kind, String sampleType, String encoding,
                                      String delimiter, boolean hasHeader,
                                      List<TableColumn> tableColumns, String draft) {
        List<Column> columns = new ArrayList<>();
        for (TableColumn column : tableColumns) {
            columns.add(new Column(column.name(), column.semantic(), column.confidence(),
                    column.generator(), column.params(), "", null, null, null, null));
        }
        List<String> notes = new ArrayList<>();
        for (Column column : columns) {
            if (column.needsReview()) {
                notes.add("字段 " + column.name() + " 置信度 " + column.confidence()
                        + "，建议人工确认");
            }
        }
        return new Result(kind, sampleType, hasHeader, encoding, null, delimiter, null, null,
                columns, notes, draft);
    }

    private static String describe(char delimiter) {
        return delimiter == '\t' ? "制表符" : String.valueOf(delimiter);
    }
}
