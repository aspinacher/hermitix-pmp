package com.bb_docs.hermitix.seed.infer;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 分隔文件（CSV/TSV）反推（见 docs/03 §4.2）：分隔符、表头、列类型与建议生成器。
 *
 * <p>分隔符靠「各行列数是否一致」判定；表头靠「首行全非数字、且至少有一列数据是数字」判定。
 */
public final class DelimitedInferrer {

    public record Inference(Charset encoding, char delimiter, boolean hasHeader,
                            List<TableColumn> columns) {
        public Inference {
            columns = List.copyOf(columns);
        }
    }

    private static final char[] DELIMITERS = {',', '\t', '|', ';'};
    private static final DateTimeFormatter YYYYMMDD =
            DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter YYYY_MM_DD =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);

    private DelimitedInferrer() {
    }

    public static Inference infer(Path file) {
        TextReader.Raw raw = TextReader.readRaw(file);
        // 按 **CSV 记录** 分行，而非物理换行：Excel 导出的「备注」列常含换行，
        // 按物理行切会把一条记录切成几段、各段字段数不一，
        // 于是 detectDelimiter 判逗号「不 consistent」，整个文件被拒。
        List<String> lines = TextReader.csvRecords(raw.text());
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("样例为空");
        }
        char delimiter = detectDelimiter(lines);
        List<String[]> rows = new ArrayList<>(lines.size());
        for (String line : lines) {
            rows.add(split(line, delimiter));
        }
        int width = rows.get(0).length;
        for (String[] row : rows) {
            if (row.length != width) {
                throw new IllegalArgumentException("各行列数不一致，无法判定分隔符 " + delimiter);
            }
        }

        boolean hasHeader = detectHeader(rows);
        if (rows.size() < 2) {
            // 只有一行：判不出表头与否（detectHeader 需要数据行做对照），
            // 但**这一行必然得当成表头**——否则下面的通用命名会把它当中的列名丢掉，
            // 反推出 文本/文本2/文本3。实测：样例 "a,b,c" 原先就落进这个坑。
            throw new IllegalArgumentException("样例只有 1 行，无法判定是否有表头"
                    + "（至少需要 2 行：表头 + 1 行数据）");
        }
        List<String[]> data = hasHeader ? rows.subList(1, rows.size()) : rows;
        if (data.isEmpty()) {
            throw new IllegalArgumentException("样例只有表头，没有数据行");
        }

        List<TableColumn> columns = new ArrayList<>(width);
        Map<String, Integer> nameCount = new HashMap<>();
        for (int i = 0; i < width; i++) {
            List<String> values = new ArrayList<>(data.size());
            for (String[] row : data) {
                values.add(row[i].strip());
            }
            TableColumn profile = profile(values);
            String name = hasHeader && !rows.get(0)[i].isBlank()
                    ? rows.get(0)[i].strip()
                    : uniqueName(profile.semantic(), nameCount);
            columns.add(new TableColumn(name, profile.semantic(), profile.confidence(),
                    profile.generator(), profile.params()));
        }
        return new Inference(raw.encoding(), delimiter, hasHeader, columns);
    }

    private static char detectDelimiter(List<String> lines) {
        char best = 0;
        int bestCount = 1;
        for (char candidate : DELIMITERS) {
            int count = -1;
            boolean consistent = true;
            for (String line : lines) {
                int fields = split(line, candidate).length;
                if (count == -1) {
                    count = fields;
                } else if (count != fields) {
                    consistent = false;
                    break;
                }
            }
            if (consistent && count > bestCount) {
                best = candidate;
                bestCount = count;
            }
        }
        if (best == 0) {
            throw new IllegalArgumentException("无法识别分隔符（已尝试 , \\t | ;）");
        }
        return best;
    }

    /**
     * 表头判定。
     *
     * <p>早先的规则是「首行全非数字，且**至少有一列数据全部是数字**」才算表头。
     * 那对纯文本 CSV（姓名/城市/状态，没有任何数字列）**恒判为无表头**——
     * 于是真正的列名 {@code custNo/name/city} 被丢掉，反推出 {@code 文本/文本2/文本3}。
     * 这类文件很常见（导出的人员表、状态表），且错得不报错，只是 silently 少了字段名。
     *
     * <p>改为判「**首行与数据行的形态是否不同**」，不再要求必须存在数字列：
     * <ul>
     *   <li>首行任一体是数字/日期/小数 → 不像表头（表头一般是文字）；</li>
     *   <li>首行与该列数据的**类型轮廓**不同（如数据全是数字、首行是文字）；
     *       或首行文本明显更像「标识符」（含下划线/驼峰/纯英文短词）→ 是表头。</li>
     * </ul>
     * 判不出一律返回 false：**没有表头的文件被误判有表头，会害得第一行数据被当字段名丢掉**，
     * 那个代价更高，所以宁可保守。
     */
    private static boolean detectHeader(List<String[]> rows) {
        if (rows.size() < 2) {
            return false;
        }
        String[] first = rows.get(0);
        // 1) 首行有任何「值形态」的数字/小数/日期 → 不像表头
        for (String cell : first) {
            String v = cell.strip();
            if (looksNumeric(v) || isDate(v, YYYYMMDD) || isDate(v, YYYY_MM_DD)) {
                return false;
            }
        }
        // 2) 至少一列：数据的形态与首行不同（数据数字 / 首行非数字）→ 典型表头
        for (int i = 0; i < first.length; i++) {
            String head = first[i].strip();
            boolean dataNumeric = true;
            for (int r = 1; r < rows.size(); r++) {
                if (!looksNumeric(rows.get(r)[i].strip())) {
                    dataNumeric = false;
                    break;
                }
            }
            if (dataNumeric && !looksNumeric(head)) {
                return true;
            }
        }
        // 3) 没有任何数字列时，靠「首行像标识符」兜底：含 _ 或驼峰，或全是英文字母
        if (looksLikeFieldNames(first)) {
            return true;
        }
        return false;
    }

    /** 首行整体像「字段名」而不是数据：标识符风格（下划线/驼峰/点）或纯英文短词。 */
    private static boolean looksLikeFieldNames(String[] first) {
        boolean any = false;
        for (String cell : first) {
            String v = cell.strip();
            if (v.isEmpty()) {
                continue;
            }
            any = true;
            if (!v.matches("[A-Za-z][A-Za-z0-9_.]*")) {
                return false;   // 有任一格是别的内容（如中文）就不采用这条兜底
            }
        }
        return any;
    }

    private static TableColumn profile(List<String> values) {
        // 日期与整数都是「纯数字」，必须先判日期（更具体）
        if (values.stream().allMatch(v -> isDate(v, YYYYMMDD))) {
            return new TableColumn("?", "日期", 0.9, "date", ", format: \"yyyyMMdd\"");
        }
        if (values.stream().allMatch(v -> isDate(v, YYYY_MM_DD))) {
            return new TableColumn("?", "日期", 0.9, "date", ", format: \"yyyy-MM-dd\"");
        }
        if (values.stream().allMatch(v -> v.matches("1[3-9]\\d{9}"))) {
            return new TableColumn("?", "手机号", 0.9, "phone", "");
        }
        if (values.stream().allMatch(v -> v.matches("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"))) {
            return new TableColumn("?", "邮箱", 0.9, "email", "");
        }
        if (values.stream().allMatch(v -> v.matches("-?\\d+"))) {
            long min = values.stream().mapToLong(Long::parseLong).min().orElse(0);
            long max = values.stream().mapToLong(Long::parseLong).max().orElse(0);
            return new TableColumn("?", "数字", 0.7, "int", ", min: " + min + ", max: " + max);
        }
        if (values.stream().allMatch(v -> v.matches("-?\\d+(\\.\\d+)?"))
                && values.stream().anyMatch(v -> v.contains("."))) {
            int scale = values.stream().mapToInt(DelimitedInferrer::decimals).max().orElse(0);
            return new TableColumn("?", "小数", 0.7, "decimal", ", scale: " + scale);
        }
        int minLen = values.stream().mapToInt(String::length).min().orElse(1);
        int maxLen = values.stream().mapToInt(String::length).max().orElse(8);
        return new TableColumn("?", "文本", 0.4, "str",
                ", minLen: " + Math.max(1, minLen) + ", maxLen: " + Math.max(1, maxLen));
    }

    /** 简易 CSV 切分：支持双引号包裹与 {@code ""} 转义。 */
    static String[] split(String line, char delimiter) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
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
                out.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        out.add(current.toString());
        return out.toArray(String[]::new);
    }

    private static boolean looksNumeric(String v) {
        return v.matches("-?\\d+(\\.\\d+)?");
    }

    private static boolean isDate(String v, DateTimeFormatter formatter) {
        try {
            LocalDate.parse(v, formatter);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static int decimals(String v) {
        int dot = v.indexOf('.');
        return dot < 0 ? 0 : v.length() - dot - 1;
    }

    private static String uniqueName(String base, Map<String, Integer> counts) {
        int n = counts.merge(base, 1, Integer::sum);
        return n == 1 ? base : base + n;
    }
}
