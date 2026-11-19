package com.bb_docs.hermitix.seed.infer;

import org.yaml.snakeyaml.Yaml;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * JSON 反推（见 docs/03 §4.4）：样例为**对象数组**，按键聚合并推断类型。
 *
 * <p>JSON 是 YAML 的子集，故用 SnakeYAML 解析（省一个 JSON 库）。类型来自解析后的真实
 * Java 类型（数字/布尔/字符串），比纯文本反推更可靠。
 */
public final class JsonInferrer {

    public record Inference(List<TableColumn> columns) {
        public Inference {
            columns = List.copyOf(columns);
        }
    }

    private static final DateTimeFormatter ISO_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter COMPACT_DATE =
            DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT);

    private JsonInferrer() {
    }

    public static Inference infer(Path file) {
        List<Map<String, Object>> objects = loadObjects(file);

        Set<String> keys = new LinkedHashSet<>();
        for (Map<String, Object> object : objects) {
            keys.addAll(object.keySet());
        }

        List<TableColumn> columns = new ArrayList<>(keys.size());
        for (String key : keys) {
            List<Object> values = new ArrayList<>();
            for (Map<String, Object> object : objects) {
                if (object.containsKey(key)) {
                    values.add(object.get(key));
                }
            }
            columns.add(profile(key, values));
        }
        return new Inference(columns);
    }

    /** 读样例为对象数组（顶层必须是 {@code [ ... ]}）。 */
    private static List<Map<String, Object>> loadObjects(Path file) {
        Object loaded = new Yaml().load(TextReader.readRaw(file).text());
        if (!(loaded instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("JSON 样例应为非空的对象数组（顶层是 [ ... ]）");
        }
        List<Map<String, Object>> objects = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("JSON 数组的元素应为对象（{ ... }）");
            }
            Map<String, Object> object = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                object.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            objects.add(object);
        }
        return objects;
    }

    /**
     * 读样例为「列（键）× 行」的文本矩阵（供形态比对等「看样例内容」的场景使用）。
     *
     * @param keys 列名：各对象键的并集，按首次出现顺序
     * @param rows 每行按 {@code keys} 顺序取值；缺失或 null → 空串
     */
    public record Table(List<String> keys, List<List<String>> rows) {
        public Table {
            keys = List.copyOf(keys);
            rows = List.copyOf(rows);
        }
    }

    /** 读 JSON 样例为文本矩阵。 */
    public static Table read(Path file) {
        List<Map<String, Object>> objects = loadObjects(file);
        Set<String> keys = new LinkedHashSet<>();
        for (Map<String, Object> object : objects) {
            keys.addAll(object.keySet());
        }
        List<String> keyList = new ArrayList<>(keys);
        List<List<String>> rows = new ArrayList<>(objects.size());
        for (Map<String, Object> object : objects) {
            List<String> cells = new ArrayList<>(keyList.size());
            for (String key : keyList) {
                Object value = object.get(key);
                cells.add(value == null ? "" : String.valueOf(value));
            }
            rows.add(cells);
        }
        return new Table(keyList, rows);
    }

    @SuppressWarnings("unchecked")
    private static TableColumn profile(String key, List<Object> values) {
        List<Object> present = values.stream().filter(Objects::nonNull).toList();
        if (present.isEmpty()) {
            return new TableColumn(key, "空白", 0.3, "str", "");
        }
        if (present.stream().anyMatch(v -> v instanceof Map || v instanceof List)) {
            return new TableColumn(key, "嵌套", 0.3, "str", "");
        }
        if (present.stream().allMatch(v -> v instanceof Integer || v instanceof Long)) {
            long min = present.stream().mapToLong(v -> ((Number) v).longValue()).min().orElse(0);
            long max = present.stream().mapToLong(v -> ((Number) v).longValue()).max().orElse(0);
            return new TableColumn(key, "数字", 0.9, "int", ", min: " + min + ", max: " + max);
        }
        if (present.stream().allMatch(v -> v instanceof Number)) {
            int scale = present.stream()
                    .mapToInt(v -> Math.max(0, new BigDecimal(String.valueOf(v)).scale()))
                    .max().orElse(0);
            return new TableColumn(key, "小数", 0.85, "decimal", ", scale: " + scale);
        }
        if (present.stream().allMatch(v -> v instanceof Boolean)) {
            return new TableColumn(key, "布尔", 0.8, "enum", ", values: [\"true\", \"false\"]");
        }
        List<String> strings = present.stream().map(String::valueOf).toList();
        if (strings.stream().allMatch(JsonInferrer::matchesIsoDate)) {
            return new TableColumn(key, "日期", 0.9, "date", ", format: \"yyyy-MM-dd\"");
        }
        if (strings.stream().allMatch(JsonInferrer::matchesCompactDate)) {
            return new TableColumn(key, "日期", 0.9, "date", ", format: \"yyyyMMdd\"");
        }
        int minLen = strings.stream().mapToInt(String::length).min().orElse(1);
        int maxLen = strings.stream().mapToInt(String::length).max().orElse(8);
        return new TableColumn(key, "文本", 0.6, "str",
                ", minLen: " + Math.max(1, minLen) + ", maxLen: " + Math.max(1, maxLen));
    }

    private static boolean matchesIsoDate(String v) {
        try {
            LocalDate.parse(v, ISO_DATE);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean matchesCompactDate(String v) {
        try {
            LocalDate.parse(v, COMPACT_DATE);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
