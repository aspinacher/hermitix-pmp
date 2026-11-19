package com.bb_docs.hermitix.mock.server.http;

import org.yaml.snakeyaml.Yaml;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **单行简写**（《平台公共/05-声明式交易》§3.5）：{@code line: <METHOD> [/<path>] -> <status> [<body>]}。
 *
 * <p>把最平凡的一类交易压到一行——body 走 YAML flow（`{pong: true}` / `[1,2]` 解析成对象/数组 → json 体；
 * 标量 → text 体）。`path` 可在行内给，也可另写 `path:`（§3.5）。产出的 {@code response} 映射直接喂
 * {@link FixedResponse#fromConfig}。
 */
public final class LineForm {

    private LineForm() {}

    /** 解析结果：method / 可选 path / 组装好的 `response:` 配置（status + json|text）。 */
    public record Parsed(String method, String path, Map<String, Object> response) {}

    public static Parsed parse(String line) {
        String s = line.trim();
        int arrow = s.indexOf("->");
        if (arrow < 0) {
            throw new IllegalArgumentException("line 缺 '->': " + line);
        }
        String[] left = s.substring(0, arrow).trim().split("\\s+");
        String right = s.substring(arrow + 2).trim();
        if (left.length == 0 || left[0].isEmpty()) {
            throw new IllegalArgumentException("line 缺 method: " + line);
        }
        String method = left[0].toUpperCase();
        String path = left.length > 1 ? left[1] : null;

        int sp = firstWhitespace(right);
        String statusStr = sp < 0 ? right : right.substring(0, sp);
        String bodyStr = sp < 0 ? null : right.substring(sp + 1).trim();
        int status;
        try {
            status = Integer.parseInt(statusStr);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("line 状态码非法: " + statusStr + "（" + line + "）");
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("status", status);
        if (bodyStr != null && !bodyStr.isEmpty()) {
            Object body = new Yaml().load(bodyStr);   // YAML flow → Map / List / 标量
            if (body instanceof Map || body instanceof List) {
                resp.put("json", body);
            } else {
                resp.put("text", String.valueOf(body));
            }
        }
        return new Parsed(method, path, resp);
    }

    private static int firstWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }
}
