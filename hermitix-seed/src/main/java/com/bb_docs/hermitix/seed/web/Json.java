package com.bb_docs.hermitix.seed.web;

import java.util.List;
import java.util.Map;

/**
 * 极小的 JSON 输出工具（避免为 Web 层再引一个 JSON 库）。
 *
 * <p>公开是因为 CLI 的 {@code --json} 也要用它：那个开关的**全部意义**就是让
 * CI 机读，若用 YAML 输出（SnakeYAML 是个 JSON 超集，dump 出来却不是合法 JSON），
 * {@code jq}/{@code JSON.parse} 直接拒识——等于给了个假开关。
 * 序列化只有这一份实现，Web 与 CLI 共用，避免第三套手写转义。
 */
public final class Json {

    private final StringBuilder sb = new StringBuilder();
    private boolean firstInScope = true;

    public static String of(Map<String, Object> map) {
        Json json = new Json();
        json.value(map);
        return json.sb.toString();
    }

    static String escape(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                // 其余 C0 控制字符（0x00~0x1F）必须转义，否则输出不是合法 JSON
                default -> out.append(c < 0x20 ? String.format("\\u%04x", (int) c) : c);
            }
        }
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    private void value(Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof Map<?, ?> map) {
            object((Map<String, Object>) map);
        } else if (v instanceof List<?> list) {
            array(list);
        } else if (v instanceof Number || v instanceof Boolean) {
            sb.append(v);
        } else {
            sb.append('"').append(escape(String.valueOf(v))).append('"');
        }
    }

    private void object(Map<String, Object> map) {
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(escape(entry.getKey())).append("\":");
            value(entry.getValue());
        }
        sb.append('}');
    }

    private void array(List<?> list) {
        sb.append('[');
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            value(list.get(i));
        }
        sb.append(']');
    }
}
