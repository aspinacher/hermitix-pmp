package com.bb_docs.hermitix.mock.server.tools;

import com.bb_docs.hermitix.mock.server.base.Csv;
import com.bb_docs.hermitix.mock.server.base.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.xml.XmlMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 报文格式转换工具（脚本 {@code request.tools.payload}）：JSON↔XML、
 * 定长字段拆分/组装、分隔符拆分/组装、KV 解析/组装。
 *
 * <p><b>挡板核心能力</b>：入站报文拆字段、出站按契约组装。用既有的 Jackson
 * （{@code server.base.Json}）与 jackson-dataformat-xml，**不引第二套 JSON 库**。
 *
 * <p>规格串（spec）口径：
 * <ul>
 *   <li>定长：{@code "acct:20;name:10;amt:12"}（名:宽度，字段顺序即报文顺序）</li>
 *   <li>分隔符：字段名逗号分隔 {@code "acct,name,amt"}</li>
 *   <li>KV：{@code kvToJson(text, "|", "=")}（记录分隔符、键值分隔符）</li>
 * </ul>
 */
public final class Payloads {

    private static final ObjectMapper JSON = Json.MAPPER;
    private static final XmlMapper XML = new XmlMapper();

    public Payloads() {
    }

    // ===== JSON ↔ XML =====

    /** JSON → XML 文本（根元素固定为 {@code request}——XML 必须单根）。 */
    public String jsonToXml(String json) {
        try {
            JsonNode node = JSON.readTree(json);
            return XML.writer().withRootName("request").writeValueAsString(node);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON→XML 失败: " + e.getMessage(), e);
        }
    }

    /** XML → JSON 文本。 */
    public String xmlToJson(String xml) {
        try {
            JsonNode node = XML.readTree(xml);
            return JSON.writeValueAsString(node);
        } catch (Exception e) {
            throw new IllegalArgumentException("XML→JSON 失败: " + e.getMessage(), e);
        }
    }

    /** JSON 美化（缩进 2 空格）——排障/打印用。 */
    public String jsonPretty(String json) {
        try {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(JSON.readTree(json));
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 格式化失败: " + e.getMessage(), e);
        }
    }

    /** 按 JSON Pointer 取一个值（{@code /data/acct}；无则返回 null），以文本返回。 */
    public String jsonGet(String json, String pointer) {
        try {
            JsonNode n = JSON.readTree(json).at(pointer);
            if (n.isMissingNode() || n.isNull()) {
                return null;
            }
            return n.isValueNode() ? n.asText() : n.toString();
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 取值失败: " + e.getMessage(), e);
        }
    }

    // ===== 定长 =====

    /**
     * 定长报文 → JSON。按 spec 的宽度顺序切分，多余部分忽略、不足补空串；
     * **每字段去尾部空格**（文本域右补空格是填充不是数据——银行定长文本域惯例；
     * 数字域左补零不受影响）。
     */
    public String fixedToJson(String text, String spec) {
        String s = text == null ? "" : text;
        Map<String, Object> out = new LinkedHashMap<>();
        int pos = 0;
        for (Map.Entry<String, Integer> f : parseSpec(spec).entrySet()) {
            int w = f.getValue();
            if (pos >= s.length()) {
                out.put(f.getKey(), "");
                continue;
            }
            int end = Math.min(s.length(), pos + w);
            String v = s.substring(pos, end);
            int last = v.length() - 1;
            while (last >= 0 && v.charAt(last) == ' ') {
                last--;
            }
            out.put(f.getKey(), v.substring(0, last + 1));
            pos = end;
        }
        return toJson(out);
    }

    /** JSON → 定长报文。值左对齐、**右补空格**到宽度；超宽则截断（定长域不允许超宽）。 */
    public String jsonToFixed(String json, String spec) {
        return buildFixed(toMap(json), spec, ' ', true);
    }

    /**
     * JSON → 定长报文（**按域**填充，银行报文混合域的正解）。
     *
     * <p>规格项三种形态（分隔符 {@code ;}）：
     * <ul>
     *   <li>{@code name:12} —— 右补空格（文本域默认）</li>
     *   <li>{@code name:12:0} —— **左补零**（数字域，如金额/账号；填充字符 {@code 0} 隐含左补）</li>
     *   <li>{@code name:12:0L} —— 显式左补；{@code name:12:0R} 显式右补（自定义字符同理）</li>
     * </ul>
     * 缺省（右补空格）与 {@link #jsonToFixed} 一致；方向/字符可**逐域不同**——
     * 这正是 {@link #jsonToFixedPadded}（整次统一）做不到的场景。
     */
    public String jsonToFixedByField(String json, String spec) {
        Map<String, Object> values = toMap(json);
        StringBuilder sb = new StringBuilder();
        for (FieldSpec f : parseFieldSpec(spec)) {
            String v = values.get(f.name()) == null ? "" : String.valueOf(values.get(f.name()));
            if (v.length() > f.width()) {
                v = v.substring(0, f.width());   // 超宽截断（定长域不允许超宽）
            }
            sb.append(f.padRight() ? padRight(v, f.width(), f.padChar()) : padLeft(v, f.width(), f.padChar()));
        }
        return sb.toString();
    }


    /**
     * JSON → 定长报文（指定填充字符与是否右补）。**填充口径为整次调用统一**
     * （所有字段同字符同方向，非按域）——混合填充（如账号左补零 + 户名右补空格）
     * 请用 {@link #jsonToFixedByField}（按域规格，逐域可不同）。
     */
    public String jsonToFixedPadded(String json, String spec, String padChar, boolean padRight) {
        char pad = padChar == null || padChar.isEmpty() ? ' ' : padChar.charAt(0);
        return buildFixed(toMap(json), spec, pad, padRight);
    }

    /** 按域填充规格的一条：字段名 + 宽度 + 填充字符 + 方向（右补=true）。 */
    private record FieldSpec(String name, int width, char padChar, boolean padRight) {
    }

    /**
     * 解析按域填充规格 {@code "acct:12:0;name:10"}。
     *
     * <p>每项：{@code 名称:宽度[:填充字符[:方向]]}；方向 {@code L}=左补、{@code R}=右补（缺省右补）。
     */
    private static List<FieldSpec> parseFieldSpec(String spec) {
        List<FieldSpec> out = new ArrayList<>();
        for (String part : splitKeepEmpty(spec, ";")) {
            String p = part.trim();
            if (p.isEmpty()) {
                continue;
            }
            String[] seg = p.split(":");
            if (seg.length < 2) {
                throw new IllegalArgumentException("定长规格项格式应为 名称:宽度[:填充字符[:方向]]，实际: " + p);
            }
            String name = seg[0].trim();
            int width;
            try {
                width = Integer.parseInt(seg[1].trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("定长规格宽度非整数: " + p, e);
            }
            if (width <= 0) {
                throw new IllegalArgumentException("定长规格宽度必须为正: " + p);
            }
            char pad = ' ';
            boolean padRight = true;
            if (seg.length >= 3 && !seg[2].isBlank()) {
                // 方向可与填充字符粘连（文档口径 name:12:0R / name:12:0L）——
                // 此前只从第 4 段读方向，粘连形态被静默忽略成隐含方向（补测揭出）。
                String padPart = seg[2].trim();
                pad = padPart.charAt(0);
                String glued = padPart.substring(1).trim();
                if (glued.equalsIgnoreCase("L")) {
                    padRight = false;
                } else if (glued.equalsIgnoreCase("R")) {
                    padRight = true;
                } else {
                    // **填充字符隐含方向惯例**：0（数字域）默认左补，其余（文本域）默认右补。
                    // 显式方向（L/R）覆盖该惯例——否则 "acct:8:0" 会变成右补零（数字域反直觉）。
                    padRight = pad != '0';
                }
            }
            if (seg.length >= 4 && !seg[3].isBlank()) {
                String dir = seg[3].trim().toUpperCase(java.util.Locale.ROOT);
                if (dir.equals("L")) {
                    padRight = false;
                } else if (dir.equals("R")) {
                    padRight = true;
                } else {
                    throw new IllegalArgumentException("定长规格方向只能是 L/R，实际: " + seg[3]);
                }
            }
            out.add(new FieldSpec(name, width, pad, padRight));
        }
        return out;
    }

    private String buildFixed(Map<String, Object> values, String spec, char pad, boolean padRight) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> f : parseSpec(spec).entrySet()) {
            String v = values.get(f.getKey()) == null ? "" : String.valueOf(values.get(f.getKey()));
            int w = f.getValue();
            if (v.length() > w) {
                v = v.substring(0, w);
            }
            sb.append(padRight ? padRight(v, w, pad) : padLeft(v, w, pad));
        }
        return sb.toString();
    }

    // ===== 分隔符 =====

    /** 分隔符报文 → JSON（字段名按 names 顺序）。 */
    public String delimToJson(String text, String delimiter, String names) {
        List<String> parts = splitKeepEmpty(text, delimiter);
        List<String> fields = splitKeepEmpty(names, ",");
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < fields.size(); i++) {
            out.put(fields.get(i).trim(), i < parts.size() ? parts.get(i) : "");
        }
        return toJson(out);
    }

    /** JSON → 分隔符报文（按 names 顺序取值）。 */
    public String jsonToDelim(String json, String delimiter, String names) {
        Map<String, Object> values = toMap(json);
        StringBuilder sb = new StringBuilder();
        List<String> fields = splitKeepEmpty(names, ",");
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) {
                sb.append(delimiter);
            }
            Object v = values.get(fields.get(i).trim());
            sb.append(v == null ? "" : v);
        }
        return sb.toString();
    }

    // ===== KV =====

    /** KV 报文（如 {@code k1=v1|k2=v2}）→ JSON。 */
    public String kvToJson(String text, String recordSep, String kvSep) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String rec : splitKeepEmpty(text, recordSep)) {
            if (rec.isBlank()) {
                continue;
            }
            int i = rec.indexOf(kvSep);
            if (i < 0) {
                out.put(rec.trim(), "");
            } else {
                out.put(rec.substring(0, i).trim(), rec.substring(i + kvSep.length()));
            }
        }
        return toJson(out);
    }

    /** JSON → KV 报文。 */
    public String jsonToKv(String json, String recordSep, String kvSep) {
        Map<String, Object> values = toMap(json);
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, Object> e : values.entrySet()) {
            if (!first) {
                sb.append(recordSep);
            }
            first = false;
            sb.append(e.getKey()).append(kvSep).append(e.getValue() == null ? "" : e.getValue());
        }
        return sb.toString();
    }

    // ===== 内部 =====

    /** 把 JSON 对象文本转 Map（供组装用）；非对象抛异常。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> toMap(String json) {
        try {
            return JSON.readValue(json, LinkedHashMap.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 解析为 Map 失败（须为对象）: " + e.getMessage(), e);
        }
    }

    /** 解析定长规格串 {@code "name:8;age:3"}，保持书写顺序。 */
    private static Map<String, Integer> parseSpec(String spec) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String part : splitKeepEmpty(spec, ";")) {
            String p = part.trim();
            if (p.isEmpty()) {
                continue;
            }
            int i = p.lastIndexOf(':');
            if (i <= 0) {
                throw new IllegalArgumentException("定长规格项格式应为 名称:宽度，实际: " + p);
            }
            String name = p.substring(0, i).trim();
            int width;
            try {
                width = Integer.parseInt(p.substring(i + 1).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("定长规格宽度非整数: " + p, e);
            }
            if (width <= 0) {
                throw new IllegalArgumentException("定长规格宽度必须为正: " + p);
            }
            out.put(name, width);
        }
        return out;
    }

    private static List<String> splitKeepEmpty(String text, String delimiter) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        if (delimiter == null || delimiter.isEmpty()) {
            out.add(text);
            return out;
        }
        int start = 0;
        while (true) {
            int i = text.indexOf(delimiter, start);
            if (i < 0) {
                out.add(text.substring(start));
                return out;
            }
            out.add(text.substring(start, i));
            start = i + delimiter.length();
        }
    }

    private static String padRight(String s, int width, char pad) {
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() < width) {
            sb.append(pad);
        }
        return sb.toString();
    }

    private static String padLeft(String s, int width, char pad) {
        StringBuilder sb = new StringBuilder();
        while (sb.length() + s.length() < width) {
            sb.append(pad);
        }
        return sb.append(s).toString();
    }

    /** JSON 对象 → 文本（保留插入顺序）。 */
    private static String toJson(Map<String, Object> map) {
        try {
            return JSON.writeValueAsString(map);
        } catch (Exception e) {
            throw new IllegalStateException("Map→JSON 失败: " + e.getMessage(), e);
        }
    }

    /** 供其它工具复用的 JSON 解析（如参数化）。 */
    static JsonNode readTree(String json) {
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 解析失败: " + e.getMessage(), e);
        }
    }

    /** 供其它工具复用：Map → JSON（保留顺序）。 */
    static String mapToJson(Map<String, Object> map) {
        return toJson(map);
    }

    /** 供其它工具复用：CSV 文本 → 记录表。 */
    static List<Map<String, String>> csvRows(String text) {
        return Csv.read(text);
    }
}
