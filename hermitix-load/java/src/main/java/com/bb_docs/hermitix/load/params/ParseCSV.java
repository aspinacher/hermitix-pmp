package com.bb_docs.hermitix.load.params;

import java.util.ArrayList;
import java.util.List;

/**
 * CSV 参数文件解析。与 Go 版 {@code internal/params.ParseCSVFile} 对应：
 *
 * <ul>
 *   <li>每行的字段拼成"一个值"（{@code "a,b,c"}）——Slot 的语义是
 *       "给出一个字符串"，多列数据在脚本里几乎总是整体使用;</li>
 *   <li>注释行（# 开头）与整行空字段跳过;</li>
 *   <li>首行表头<b>谨慎</b>剥离：同时满足"首行某列非数字"且"后续某行
 *       同列是数字"才认定是表头。无脑跳首行会把"恰好第一行就是真实
 *       数据"的文件吃掉一条——sequential 下整个取值序列偏移一位，
 *       每个虚拟用户拿到的都是别人的数据，且不报错。宁可漏判，
 *       不可错判。</li>
 * </ul>
 */
final class ParseCSV {

    private ParseCSV() {
    }

    public static List<String> parse(String content) {
        List<String[]> records = splitRecords(content);
        List<String> out = new ArrayList<>();
        for (String[] rec : records) {
            // 跳过注释行与整行空行：逗号分隔的空行会被解析成多个空字段。
            if (rec.length == 0 || isComment(rec[0]) || allEmpty(rec)) {
                continue;
            }
            out.add(String.join(",", rec));
        }
        return stripHeader(records, out);
    }

    /**
     * 最小 CSV 切分：支持引号包裹的字段里含逗号。
     *
     * <p>Go 侧用 {@code encoding/csv}（理由：手写 split 会在含逗号/
     * 换行的引号字段上出错）。Java 手写这一个等价切分，保持 params 包
     * 零外部依赖（thirdparty 已有的 snakeyaml/groovy/luaj 都不是干这个的）。
     */
    private static List<String[]> splitRecords(String content) {
        List<String[]> records = new ArrayList<>();
        List<String> field = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        boolean anyCell = false;

        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    // 引号内双引号 = 一个字面引号
                    if (i + 1 < content.length() && content.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
                continue;
            }
            switch (c) {
                case '"':
                    inQuotes = true;
                    anyCell = true;
                    break;
                case ',':
                    field.add(cell.toString());
                    cell.setLength(0);
                    anyCell = false;
                    break;
                case '\r':
                    break;
                case '\n':
                    if (anyCell || cell.length() > 0 || !field.isEmpty()) {
                        field.add(cell.toString());
                        records.add(field.toArray(new String[0]));
                        field = new ArrayList<>();
                        cell.setLength(0);
                        anyCell = false;
                    }
                    break;
                default:
                    cell.append(c);
                    anyCell = false;
                    break;
            }
        }
        if (anyCell || cell.length() > 0 || !field.isEmpty()) {
            field.add(cell.toString());
            records.add(field.toArray(new String[0]));
        }
        return records;
    }

    private static List<String> stripHeader(List<String[]> records, List<String> out) {
        if (records.size() < 2 || out.size() < 2) {
            return out;
        }
        String[] first = records.get(0);
        for (int col = 0; col < first.length; col++) {
            String headCell = first[col].strip();
            if (headCell.isEmpty() || isNumericLike(headCell)) {
                continue;
            }
            // 首行这一列不是数字；看后面有没有一行在这列上是数字。
            for (int r = 1; r < records.size(); r++) {
                String[] rec = records.get(r);
                if (col >= rec.length) {
                    continue;
                }
                if (isNumericLike(rec[col].strip())) {
                    return out.subList(1, out.size());
                }
            }
        }
        return out;
    }

    /**
     * 判断一个字段是否像数字（粗判，不承担解析职责）。
     *
     * <p>接受整数、小数、负号、千分位逗号与 k/m 单位后缀：金额列常写成
     * "320.50" 或 "12k"，判成非数字会让表头判定失效。
     */
    private static boolean isNumericLike(String s) {
        if (s.isEmpty()) {
            return false;
        }
        boolean digits = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                digits = true;
            } else if (c == '.' || c == '-' || c == '+' || c == ',') {
                // 至少得有一个数字（digits 兜底）
            } else if (c == 'k' || c == 'K' || c == 'm' || c == 'M') {
                // 单位后缀
            } else {
                return false;
            }
        }
        return digits;
    }

    private static boolean isComment(String first) {
        return first.strip().startsWith("#");
    }

    private static boolean allEmpty(String[] rec) {
        for (String c : rec) {
            if (!c.strip().isEmpty()) {
                return false;
            }
        }
        return true;
    }
}