package com.bb_docs.hermitix.mock.server.base;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 CSV 读写（RFC 4180 口径）：给「服务器清单」这类**表格导入导出**用。
 *
 * <p><b>为什么自己写而不引库</b>：需求只是「一条记录 = 一行文本」，引依赖不划算；
 * 但**引号 / 换行 / 中文**这三个坑必须处理对，所以集中在这一处实现——一个语义只有一个实现。
 *
 * <ul>
 *   <li><b>写</b>：值里含 {@code , " \r \n} 时加引号，内部 {@code "} 双写；</li>
 *   <li><b>读</b>：识别被引号包裹的字段（可含逗号与**换行**）、{@code ""} 反转义、CRLF/LF 兼容、容忍末行空行；</li>
 *   <li><b>编码</b>：导出带 <b>UTF-8 BOM</b>（Excel 双击打开中文才不乱码），导入时自动剥掉 BOM。</li>
 * </ul>
 *
 * <p>注意：不做类型推断——**所有值都是字符串**，由调用方按自己的字段语义解读
 * （例如 {@code sshPort} 转 int、{@code managed} 转 boolean）。
 */
public final class Csv {

    /** UTF-8 BOM：Excel 认它才会按 UTF-8 解析（否则中文乱码）。 */
    public static final String BOM = String.valueOf((char) 0xFEFF);

    private Csv() {
    }

    /** 单行记录 → CSV 一行（按需加引号）。 */
    public static String line(List<String> cells) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(escape(cells.get(i)));
        }
        return sb.toString();
    }

    /** 完整表格 → CSV 文本（**含 BOM**，行尾用 CRLF，Excel 与记事本都正常）。 */
    public static String write(List<String> headers, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder(BOM);
        sb.append(line(headers)).append("\r\n");
        for (List<String> r : rows) {
            sb.append(line(r)).append("\r\n");
        }
        return sb.toString();
    }

    /**
     * CSV 文本 → 记录表（首行作表头）。
     *
     * <p>表头名会 {@code trim}；跳过空表头列、跳过整行皆空的记录（Excel 常在末尾留空行）。
     */
    public static List<Map<String, String>> read(String text) {
        List<List<String>> rows = parse(text);
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> headers = new ArrayList<>();
        for (String h : rows.get(0)) {
            headers.add(h == null ? "" : h.trim());
        }
        List<Map<String, String>> out = new ArrayList<>();
        for (List<String> r : rows.subList(1, rows.size())) {
            Map<String, String> m = new LinkedHashMap<>();
            for (int i = 0; i < headers.size(); i++) {
                if (headers.get(i).isEmpty()) {
                    continue;
                }
                m.put(headers.get(i), i < r.size() ? r.get(i) : "");
            }
            if (m.values().stream().allMatch(v -> v == null || v.isBlank())) {
                continue;
            }
            out.add(m);
        }
        return out;
    }

    /** 按 RFC 4180 切成「行 × 字段」。 */
    static List<List<String>> parse(String raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        String text = raw.startsWith(BOM) ? raw.substring(1) : raw;
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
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
            if (c == '"' && cell.isEmpty()) {
                inQuotes = true;
            } else if (c == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                cell.append(c);
            }
        }
        if (!cell.isEmpty() || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        // 丢掉「只有一个空字段」的行（Excel 末尾空行 / 尾随换行造成）
        rows.removeIf(r -> r.size() == 1 && r.get(0).isBlank());
        return rows;
    }

    private static String escape(String v) {
        String s = v == null ? "" : v;
        boolean needQuote = s.indexOf(',') >= 0 || s.indexOf('"') >= 0
            || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0;
        return needQuote ? '"' + s.replace("\"", "\"\"") + '"' : s;
    }
}
