package com.bb_docs.hermitix.seed.infer;

import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;

import java.util.List;

/** 由反推结果生成脚本草稿（见 docs/03 §6）。字段名与生成器为建议值，需人工确认。 */
public final class DraftScript {

    private DraftScript() {
    }

    public static String draft(FixedLengthInferrer.Inference inference) {
        StringBuilder sb = new StringBuilder();
        sb.append("// hermitix-seed 反推草稿 —— 字段名与生成器为建议值，请人工确认（见 docs/03 §6）\n");
        sb.append("dataset(\"数据\") {\n");
        sb.append("    rows 1000                                  // TODO 待确认\n");
        for (ColumnGuess guess : inference.columns()) {
            sb.append("    field \"").append(guess.column().field()).append("\", type: \"")
                    .append(guess.generator()).append("\"").append(guess.params())
                    .append("   // ").append(guess.semantic())
                    .append(" 置信度 ").append(String.format("%.2f", guess.confidence()));
            if (!guess.note().isEmpty()) {
                sb.append("；").append(guess.note());
            }
            sb.append("\n");
        }
        sb.append("    output \"文件\", sink: \"fixed-file\", path: \"{entity}.txt\",\n");
        sb.append("        encoding: \"").append(inference.encoding().name()).append("\",\n");
        sb.append("        columns: [\n");
        for (ColumnGuess guess : inference.columns()) {
            ColumnSpec c = guess.column();
            sb.append("            [field: \"").append(c.field())
                    .append("\", at: ").append(c.at())
                    .append(", len: ").append(c.len())
                    .append(", align: \"").append(c.align() == ColumnSpec.Align.RIGHT ? "right" : "left")
                    .append("\", pad: \"").append(c.pad()).append("\"],\n");
        }
        sb.append("        ]\n");
        sb.append("}\n");
        return sb.toString();
    }

    /** 由分隔文件反推结果生成草稿（无 columns，值按字段顺序写出）。 */
    public static String delimited(DelimitedInferrer.Inference inference) {
        StringBuilder sb = new StringBuilder();
        sb.append("// hermitix-seed 反推草稿（分隔文件）—— 字段名与生成器为建议值，请人工确认（见 docs/03 §6）\n");
        sb.append("dataset(\"数据\") {\n");
        sb.append("    rows 1000                                  // TODO 待确认\n");
        for (TableColumn column : inference.columns()) {
            sb.append("    field \"").append(column.name()).append("\", type: \"")
                    .append(column.generator()).append("\"").append(column.params())
                    .append("   // ").append(column.semantic())
                    .append(" 置信度 ").append(String.format("%.2f", column.confidence())).append("\n");
        }
        sb.append("    output \"文件\", sink: \"csv\", path: \"{entity}.csv\",\n");
        sb.append("        encoding: \"").append(inference.encoding().name()).append("\"");
        if (inference.delimiter() != ',') {
            sb.append(",\n        delimiter: \"")
                    .append(inference.delimiter() == '\t' ? "\\t" : String.valueOf(inference.delimiter()))
                    .append("\"");
        }
        sb.append("\n}\n");
        return sb.toString();
    }

    /** 由 Excel 反推结果生成草稿（产出 excel 输出端）。 */
    public static String excel(List<TableColumn> columns) {
        return fieldsOnly("Excel", columns,
                "    output \"文件\", sink: \"excel\", path: \"{entity}.xlsx\"\n");
    }

    /** 由数据库表结构反推结果生成草稿（输出端留 TODO，需填 profile）。 */
    public static String db(List<TableColumn> columns, String table) {
        return fieldsOnly("数据库表 " + table, columns,
                "    // TODO 配置入库输出端，例如：\n"
                        + "    // output \"入库\", sink: \"jdbc\", profile: \"test\", table: \"" + table + "\"\n");
    }

    /** 由 JSON 反推结果生成草稿（JSON sink 尚未实现，输出端留 TODO）。 */
    public static String json(List<TableColumn> columns) {
        return fieldsOnly("JSON", columns,
                "    // TODO 补充输出端，例如：output \"文件\", sink: \"csv\", path: \"{entity}.csv\"\n");
    }

    /**
     * 在草稿顶部插一段**格式歧义**提示（返回带提示的新草稿）。
     *
     * <p>为什么需要它：{@code infer} 对分隔样例默认按**定长**反推（定长优先，
     * 见 {@code Main.InferCommand#autoDetect}），只在 stdout 打一句
     * 「该样例按分隔文件也能解释」。但 stdout 是**一次性的**，
     * 用户真正留下、过几天再回来 {@code run} 的是 <b>{@code -o} 写出那个文件</b>——
     * 里面没有任何痕迹说明"这份定长布局可能是错的"。
     * 实测：CSV {@code 0001,张三} 三行，auto 反推成 3 列定长（把逗号当成数据），
     * 草稿里一字未提，照它 run 出来的产物与原始样例格式完全不同。
     *
     * <p>提示写成**注释**，所以不影响脚本可读性、也不改变任何解析行为。
     */
    public static String annotateAmbiguity(String draft, char delimiter, int columns) {
        String note = "// ⚠️ 格式歧义：该样例按「分隔文件（分隔符 "
                + (delimiter == '\t' ? "\\t" : String.valueOf(delimiter))
                + "，" + columns + " 列）」也能解释。\n"
                + "// 本草稿是按定长反推的那一版；若原始样例本是 CSV/TSV，\n"
                + "// 请改用 `hermitix-seed infer <样例> --type delimited -o <本文件>` 重新生成。\n";
        int nl = draft.indexOf('\n');
        if (nl < 0) {
            return note + draft;
        }
        // 插在第一行注释之后，保持首行仍是身份说明
        return draft.substring(0, nl + 1) + note + draft.substring(nl + 1);
    }

    private static String fieldsOnly(String title, List<TableColumn> columns, String tail) {
        StringBuilder sb = new StringBuilder();
        sb.append("// hermitix-seed 反推草稿（").append(title)
                .append("）—— 字段名与生成器为建议值，请人工确认（见 docs/03 §6）\n");
        sb.append("dataset(\"数据\") {\n");
        sb.append("    rows 1000                                  // TODO 待确认\n");
        for (TableColumn column : columns) {
            sb.append("    field \"").append(column.name()).append("\", type: \"")
                    .append(column.generator()).append("\"").append(column.params())
                    .append("   // ").append(column.semantic())
                    .append(" 置信度 ").append(String.format("%.2f", column.confidence())).append("\n");
        }
        sb.append(tail);
        sb.append("}\n");
        return sb.toString();
    }
}
