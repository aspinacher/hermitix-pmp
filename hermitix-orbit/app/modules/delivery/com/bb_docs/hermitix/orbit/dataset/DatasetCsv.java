package com.bb_docs.hermitix.orbit.dataset;

import java.util.ArrayList;
import java.util.List;

/**
 * CSV 的**极简解析 + 脱敏**（S-220 MVP）：首行作表头，数据行按列喂参（16 册 §一）。
 *
 * <p>解析范围（MVP 有意从窄）：逗号分隔、支持双引号包 cell（内含逗号 / 转义 \"\"），
 * **不支持**跨行 cell 与其它方言——真实需要时换 commons-csv，不为猜测的需求引依赖。</p>
 *
 * <p>**脱敏**（16 册 §四纪律 1）：导入的生产数据**必须先脱敏**——按**列名**识别敏感列
 * （手机号 / 身份证 / 卡号），命中即按各自的遮蔽规则替换；脱敏由导入开关
 * dataset.import.sanitize 控制（**默认强制**，16 册口径），关闭需管理员显式改配置。</p>
 */
final class DatasetCsv {

    private DatasetCsv() {
    }

    /** 解析结果：columns = 表头（去空白），rows = 数据行（与表头对齐；短行补空串）。 */
    record Parsed(List<String> columns, List<List<String>> rows) {
    }

    static Parsed parse(String csv) {
        List<String> columns = new ArrayList<>();
        List<List<String>> rows = new ArrayList<>();
        boolean first = true;
        for (String rawLine : csv.split("\\r\\n|\\n|\\r")) {
            if (rawLine.isBlank()) {
                continue;
            }
            List<String> cells = splitLine(rawLine);
            if (first) {
                for (String cell : cells) {
                    columns.add(cell.trim());
                }
                first = false;
                continue;
            }
            List<String> row = new ArrayList<>();
            for (int i = 0; i < columns.size(); i++) {
                row.add(i < cells.size() ? cells.get(i) : "");
            }
            rows.add(row);
        }
        return new Parsed(columns, rows);
    }

    /** 单行拆分：逗号分隔；双引号包住的 cell 里逗号不拆、两个引号转义成一个引号。 */
    private static List<String> splitLine(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(ch);
                }
            } else if (ch == '"') {
                inQuotes = true;
            } else if (ch == ',') {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(ch);
            }
        }
        cells.add(cell.toString());
        return cells;
    }

    /** 脱敏：按列名命中的列做遮蔽（手机号留前 3 后 4；身份证留前 4 后 2；卡号只留后 4）。 */
    static List<List<String>> sanitize(List<String> columns, List<List<String>> rows) {
        List<Integer> phones = new ArrayList<>();
        List<Integer> idCards = new ArrayList<>();
        List<Integer> cards = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            String name = columns.get(i).toLowerCase();
            if (name.matches(".*(手机|phone|mobile).*")) {
                phones.add(i);
            } else if (name.matches(".*(身份证|idcard|id_card).*")) {
                idCards.add(i);
            } else if (name.matches(".*(卡号|card).*")) {
                cards.add(i);
            }
        }
        if (phones.isEmpty() && idCards.isEmpty() && cards.isEmpty()) {
            return rows;
        }
        List<List<String>> masked = new ArrayList<>();
        for (List<String> row : rows) {
            List<String> copy = new ArrayList<>(row);
            for (int i : phones) {
                copy.set(i, copy.get(i).replaceAll("(\\d{3})\\d{4}(\\d{4})", "$1****$2"));
            }
            for (int i : idCards) {
                copy.set(i, copy.get(i).replaceAll("(\\d{4})\\d+(\\d{2})", "$1********$2"));
            }
            for (int i : cards) {
                copy.set(i, copy.get(i).replaceAll("\\d+(\\d{4})", "****$1"));
            }
            masked.add(copy);
        }
        return masked;
    }

    /** 脱敏后的 CSV 文本（下载与 FileStore 同一份）。 */
    static String toCsv(List<String> columns, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.join(",", columns));
        for (List<String> row : rows) {
            sb.append(System.lineSeparator());
            List<String> quoted = new ArrayList<>();
            for (String cell : row) {
                quoted.add(cell.contains(",") || cell.contains("\"")
                        ? '"' + cell.replace("\"", "\"\"") + '"' : cell);
            }
            sb.append(String.join(",", quoted));
        }
        return sb.toString();
    }
}
