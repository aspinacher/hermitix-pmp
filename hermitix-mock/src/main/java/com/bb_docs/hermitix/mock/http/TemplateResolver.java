package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 声明式交易的**表达式求值**（《平台公共/05-声明式交易》§3.2 / §4 的 S2 子集）。
 *
 * <p>语法：{@code ${source[.field][:-default]}}；source ∈
 * {@code path}（路径参数；裸 {@code path} = 请求路径）/ {@code query} / {@code header} /
 * {@code body}（裸 = 原始体）/ {@code method}。**无算术、无函数、无循环**（§4）。
 *
 * <p>求值失败（字段不存在且无默认）→ **空串**（§4 建议口径，据此定 §7.2）。
 */
final class TemplateResolver {

    private static final Pattern TOKEN = Pattern.compile("\\$\\{([^}]*)}");

    private TemplateResolver() {}

    /** 对字符串模板做替换（文本 / html / xml / 头值用）。 */
    static String render(String template, HttpRequestContext req) {
        if (template == null || template.indexOf("${") < 0) {
            return template;
        }
        Matcher m = TOKEN.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(resolve(m.group(1), req)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 对 JSON 结构做替换（递归：**字符串值**模板化，键不动）。switch 模式匹配（JDK 21）。 */
    static Object renderJson(Object v, HttpRequestContext req) {
        return switch (v) {
            case String s -> render(s, req);
            case Map<?, ?> m -> {
                Map<String, Object> out = new LinkedHashMap<>();
                m.forEach((k, val) -> out.put(String.valueOf(k), renderJson(val, req)));
                yield out;
            }
            case List<?> l -> {
                List<Object> out = new ArrayList<>(l.size());
                for (Object e : l) {
                    out.add(renderJson(e, req));
                }
                yield out;
            }
            default -> v;
        };
    }

    /** 解析一个 {@code ${...}} 内部串：{@code expr} 或 {@code expr:-default}。 */
    static String resolve(String expr, HttpRequestContext req) {
        String e = expr;
        String def = "";
        int i = expr.indexOf(":-");
        if (i >= 0) {
            e = expr.substring(0, i);
            def = expr.substring(i + 2);
        }
        String v = lookup(e.trim(), req);
        return v != null ? v : def;
    }

    /** 求值：未知来源 / 字段缺失 → null（由 {@link #resolve} 落默认值或空串）。 */
    private static String lookup(String e, HttpRequestContext req) {
        int dot = e.indexOf('.');
        String src = dot >= 0 ? e.substring(0, dot) : e;
        String key = dot >= 0 ? e.substring(dot + 1) : "";
        return switch (src) {
            case "method" -> req.getMethodName();
            case "path" -> key.isEmpty() ? req.getUri() : req.getPathParam(key);
            // query / header：**空串按缺失**处理（→ 走默认）——对齐 Go/Rust 的 getter 口径
            // （它们 missing 与 present-empty 都返回空串）。否则 `?q=` 三端会不一致（Java 用 ""、另两端走默认）。
            case "query" -> emptyAsNull(req.getQueryParam(key));
            case "header" -> {
                List<String> hv = req.getHeaders().get(key);
                yield hv != null && !hv.isEmpty() ? emptyAsNull(hv.get(0)) : null;
            }
            case "body" -> key.isEmpty() ? req.getBody() : jsonField(req.getBody(), key);
            default -> null;
        };
    }

    /** 空串按「缺失」处理（→ null → 走默认值）。 */
    private static String emptyAsNull(String v) {
        return (v == null || v.isEmpty()) ? null : v;
    }

    /** 从请求体 JSON 取字段（支持 {@code a.b} / {@code a.0.b} 点路径）；取不到 / 非 JSON → null。 */
    private static String jsonField(String body, String path) {
        if (body == null || body.isEmpty()) {
            return null;
        }
        try {
            Object node = Json.MAPPER.readValue(body, Object.class);
            for (String seg : path.split("\\.")) {
                if (node instanceof Map<?, ?> m) {
                    node = m.get(seg);
                } else if (node instanceof List<?> l) {
                    int idx;
                    try {
                        idx = Integer.parseInt(seg);
                    } catch (NumberFormatException nfe) {
                        return null;
                    }
                    node = (idx >= 0 && idx < l.size()) ? l.get(idx) : null;
                } else {
                    return null;
                }
            }
            if (node == null) {
                return null;
            }
            return node instanceof String s ? s
                : (node instanceof Map || node instanceof List)
                    ? Json.MAPPER.writeValueAsString(node)
                    : String.valueOf(node);
        } catch (Exception e) {
            return null;
        }
    }
}
