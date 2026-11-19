package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 字段参数读写（见 docs/01 §5、docs/17 §6）——「人工微调」的落地：
 * 表单改参数 → **定向文本替换**脚本里的对应片段，**不重排、不重格式化**整个脚本，
 * 保证 git diff 干净。
 *
 * <p>只做「在某个实体的某个字段声明里设置一个参数」这一件事：同名参数替换值，
 * 不存在则插入；支持跨多行的字段声明。
 */
public final class ParamService {

    private ParamService() {
    }

    /** 读某字段的参数（type + 自身参数），供 GUI/Web 生成表单。 */
    public static Map<String, Object> read(Path scriptFile, String entityName, String fieldName) {
        FieldDef field = find(new ScriptLoader().load(scriptFile), entityName, fieldName);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("type", field.type());
        params.putAll(field.params());
        return params;
    }

    /** 在内存中改写脚本文本；调用方决定是否落盘（便于预览差异）。 */
    public static String rewrite(String scriptText, String entityName, String fieldName,
                                 String key, Object value) {
        List<String> lines = new ArrayList<>(Arrays.asList(scriptText.split("\n", -1)));
        int statementStart = locateField(lines, entityName, fieldName);

        int statementEnd = statementStart;
        while (continues(lines, statementStart, statementEnd) && statementEnd < lines.size() - 1) {
            statementEnd++;
        }

        String statement = String.join("\n", lines.subList(statementStart, statementEnd + 1));
        String updated = setParam(statement, fieldName, key, render(value));

        List<String> replaced = new ArrayList<>();
        replaced.addAll(lines.subList(0, statementStart));
        replaced.addAll(Arrays.asList(updated.split("\n", -1)));
        replaced.addAll(lines.subList(statementEnd + 1, lines.size()));
        return String.join("\n", replaced);
    }

    /**
     * 改写并写回脚本文件。
     *
     * <p>写前先做**参数名校验**（见 {@link #requireReadableParam}）：这个字段的生成器
     * 若不读 {@code key}，写了也是白写——check 不红、run 不报，它就安静地躺在脚本里。
     */
    public static void write(Path scriptFile, String entityName, String fieldName,
                             String key, Object value) {
        write(scriptFile, entityName, fieldName, key, value, null);
    }

    /**
     * 带参数名校验的写回。{@code known} 为 {@code null} 时跳过校验（行为与
     * {@link #write(Path, String, String, String, Object)} 完全一致）。
     *
     * <p>三端（CLI/Web/GUI）都应当传真注册表——这是它们共用的唯一落盘点，
     * 在这一处拦，三个前端同时受益。
     */
    public static void write(Path scriptFile, String entityName, String fieldName,
                             String key, Object value,
                             com.bb_docs.hermitix.seed.kernel.GeneratorRegistry known) {
        if (known != null) {
            requireReadableParam(scriptFile, entityName, fieldName, key, known);
        }
        // 脚本与配置同样不能自证编码：GBK 工作区的脚本就是 GBK 字节，
        // 而 param set 是**就地改写**——读错编码不只是报错，
        // 一旦读成功就会把用户的文件整体转码成 UTF-8（git diff 全行变红）。
        // 故必须按原编码读、按同一编码写回。
        com.bb_docs.hermitix.seed.infer.TextReader.Raw raw;
        try {
            raw = com.bb_docs.hermitix.seed.infer.TextReader.readRaw(scriptFile);
        } catch (RuntimeException e) {
            throw new UncheckedIOException("无法读取脚本：" + scriptFile
                    + "（已按 UTF-8/GBK/GB18030 探测编码）",
                    new IOException(e.getMessage(), e));
        }
        try {
            Files.writeString(scriptFile,
                    rewrite(raw.text(), entityName, fieldName, key, value),
                    raw.encoding());
        } catch (IOException e) {
            throw new UncheckedIOException("无法写入脚本：" + scriptFile, e);
        }
    }

    /**
     * 拦住"这个生成器根本不读这个参数"的写入。
     *
     * <p>为什么必须拦：实测给 {@code dict} 字段 {@code param set unicorn 1}，
     * 它照写进脚本，而后 {@code check} 报「校验通过」、{@code run} 照常产出，
     * **没有任何一处会为这个参数变红**——它就那么安静地躺在脚本里，永不生效。
     * 这是 CLAUDE.md 坑 11 的「幽灵字段」，方向相反：那回是"声明了不读"，
     * 这回是"用户写了个没人读的"。
     *
     * <p>报错必须**直接说该字段能用什么**，否则用户只知道"不让设"却不知道该设什么，
     * 那跟没有校验一样没用（照 {@code requireEnvPassword} 那条：说病因，也给出路）。
     *
     * <p>只拦"该生成器一个参数都没声明"这种确定无疑的情况；生成器没实现
     * {@code params()} 自描述时（第三方插件可能偷懒）**放行**——
     * 那时无从判断，报错会把合法写入全挡住（宁可漏报，不要误报）。
     */
    private static void requireReadableParam(Path scriptFile, String entityName, String fieldName,
                                             String key,
                                             com.bb_docs.hermitix.seed.kernel.GeneratorRegistry known) {
        FieldDef field;
        try {
            field = find(new ScriptLoader().load(scriptFile), entityName, fieldName);
        } catch (RuntimeException e) {
            return;   // 实体/字段定位不了：交给 locateField 去报更准的错
        }
        var generator = known.generator(field.type());
        if (generator == null || generator.params().isEmpty()) {
            return;
        }
        for (var spec : generator.params()) {
            if (spec.key().equals(key)) {
                return;
            }
        }
        java.util.List<String> usable = new ArrayList<>();
        for (var spec : generator.params()) {
            usable.add(spec.key());
        }
        throw new IllegalArgumentException("生成器 " + field.type() + "（字段 " + fieldName
                + "）没有参数 " + key + "，设了也不会生效（check 与 run 都不会报）；"
                + "可用参数：" + usable);
    }

    // ---- 内部 ----

    private static FieldDef find(ScriptDef script, String entityName, String fieldName) {
        EntityDef entity = script.entities().stream()
                .filter(e -> e.name().equals(entityName)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("脚本里没有实体：" + entityName));
        return entity.fields().stream()
                .filter(f -> f.name().equals(fieldName)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "实体 " + entityName + " 里没有字段：" + fieldName));
    }

    /** 定位字段声明所在的行号（在该 dataset 块内，且跳过 output 的 columns 列表）。 */
    private static int locateField(List<String> lines, String entityName, String fieldName) {
        String marker = "dataset(\"" + entityName + "\"";
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(marker)) {
                start = i;
                break;
            }
        }
        if (start < 0) {
            throw new IllegalArgumentException("脚本里没有实体：" + entityName);
        }

        String fieldMarker = "field \"" + fieldName + "\"";
        int braces = 0;
        for (int i = start; i < lines.size(); i++) {
            int before = braces;
            braces += braceDelta(lines.get(i));
            if (i == start) {
                continue;
            }
            if (before > 0 && braces == 0) {
                break;   // 块已结束
            }
            if (before > 0 && lines.get(i).contains(fieldMarker)) {
                return i;
            }
        }
        throw new IllegalArgumentException("实体 " + entityName + " 里没有字段：" + fieldName);
    }

    /** 花括号净增量（忽略字符串内的括号）。 */
    private static int braceDelta(String line) {
        int delta = 0;
        boolean inQuote = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuote = !inQuote;
            } else if (!inQuote) {
                if (c == '{') {
                    delta++;
                } else if (c == '}') {
                    delta--;
                }
            }
        }
        return delta;
    }

    /** 判断字段声明是否还没写完（行尾逗号，或括号/方括号未闭合）。 */
    private static boolean continues(List<String> lines, int start, int end) {
        String joined = String.join("\n", lines.subList(start, end + 1));
        if (joined.stripTrailing().endsWith(",")) {
            return true;
        }
        return depth(joined) > 0;
    }

    private static int depth(String text) {
        int depth = 0;
        boolean inQuote = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                inQuote = !inQuote;
            } else if (!inQuote) {
                if (c == '[' || c == '{' || c == '(') {
                    depth++;
                } else if (c == ']' || c == '}' || c == ')') {
                    depth--;
                }
            }
        }
        return depth;
    }

    /** 在字段声明里设置参数：同名替换值，否则插到字段名之后。 */
    private static String setParam(String statement, String fieldName, String key, String rendered) {
        Matcher matcher = Pattern.compile("\\b" + Pattern.quote(key) + "\\s*:").matcher(statement);
        if (matcher.find()) {
            int valueStart = matcher.end();
            int valueEnd = endOfValue(statement, valueStart);
            return statement.substring(0, valueStart) + " " + rendered + statement.substring(valueEnd);
        }
        int nameEnd = statement.indexOf("\"" + fieldName + "\"");
        if (nameEnd < 0) {
            throw new IllegalArgumentException("无法识别字段声明：" + fieldName);
        }
        int insertAt = nameEnd + fieldName.length() + 2;
        return statement.substring(0, insertAt) + ", " + key + ": " + rendered
                + statement.substring(insertAt);
    }

    /** 参数值的结束位置：顶层逗号或闭合括号。 */
    private static int endOfValue(String text, int from) {
        int depth = 0;
        boolean inQuote = false;
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                inQuote = !inQuote;
            } else if (!inQuote) {
                if (c == '[' || c == '{' || c == '(') {
                    depth++;
                } else if (c == ']' || c == '}' || c == ')') {
                    if (depth == 0) {
                        return i;
                    }
                    depth--;
                } else if (c == ',' && depth == 0) {
                    return i;
                }
            }
        }
        return text.length();
    }

    /** 把命令行/表单里的文本转成合适的脚本字面量（CLI 与 Web 共用）。 */
    public static Object parseText(String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.equals("true") || trimmed.equals("false")) {
            return Boolean.parseBoolean(trimmed);
        }
        if (trimmed.matches("-?\\d+")) {
            return Long.parseLong(trimmed);
        }
        if (trimmed.matches("-?\\d+\\.\\d+")) {
            return new java.math.BigDecimal(trimmed);
        }
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            String inner = trimmed.substring(1, trimmed.length() - 1).trim();
            return inner.isEmpty() ? List.of()
                    : Arrays.stream(inner.split(",")).map(String::trim).toList();
        }
        return trimmed;
    }

    /** 把 Java 值渲染成脚本里的字面量。 */
    static String render(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        if (value instanceof List<?> list) {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(render(list.get(i)));
            }
            return sb.append(']').toString();
        }
        return '"' + String.valueOf(value).replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }
}
