package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 声明式交易的**响应**（《平台公共/05-声明式交易》§3 的 S1+S2+S3 子集）：
 * 固定响应（status / text|json|html|xml / headers）、`${...}` 取值（§3.2），
 * 以及**分支** `rules`/`when` + `default`（§3.3）。命中声明式交易不跑脚本，由 handler 请求时渲染。
 */
public final class FixedResponse {

    private static final Logger log = LoggerFactory.getLogger(FixedResponse.class);

    /** 一条响应定义（S1/S2/S4 的字段；`delayMs` 见 §3.4）。 */
    private record Spec(int status, String kind, Object value, Map<String, String> headers, long delayMs) {}

    /** 一条分支：`when` 条件 + 命中时的响应（§3.3）。 */
    private record Rule(String when, Spec spec) {}

    // 空 ⇒ 无分支，直接用 defaultSpec
    private final List<Rule> rules;
    private final Spec defaultSpec;

    private FixedResponse(List<Rule> rules, Spec defaultSpec) {
        this.rules = rules;
        this.defaultSpec = defaultSpec;
    }

    /** 从 `response:` 的 YAML 映射解析（S1 / S2 / S3）。 */
    @SuppressWarnings("unchecked")
    public static FixedResponse fromConfig(Map<String, Object> cfg) {
        if (cfg.get("rules") instanceof List<?> rawRules) {
            List<Rule> rules = new ArrayList<>();
            for (Object o : rawRules) {
                if (o instanceof Map<?, ?> rm) {
                    Map<String, Object> m = (Map<String, Object>) rm;
                    String when = m.get("when") == null ? null : m.get("when").toString();
                    if (when == null) {
                        log.warn("response.rules 缺 when，跳过该规则");
                        continue;
                    }
                    rules.add(new Rule(when, specFrom(m)));
                }
            }
            Spec def = cfg.get("default") instanceof Map<?, ?> dm
                ? specFrom((Map<String, Object>) dm) : emptySpec();
            return new FixedResponse(rules, def);
        }
        return new FixedResponse(List.of(), specFrom(cfg));
    }

    /** 请求时：按 rules 顺序取**首个 when 命中**者，否则 default；再渲染（S1+S2）。 */
    public Rendered render(HttpRequestContext req) {
        Spec spec = defaultSpec;
        for (Rule r : rules) {
            if (whenMatches(r.when(), req)) {
                spec = r.spec();
                break;
            }
        }
        return renderSpec(spec, req);
    }

    /** `when`：`<模板> == "literal"` 或 `!=`（**只做字符串比较**，§4）。 */
    private static boolean whenMatches(String when, HttpRequestContext req) {
        String w = when.trim();
        int eq = w.indexOf("==");
        int ne = w.indexOf("!=");
        int op;
        boolean isNe;
        if (ne >= 0 && (eq < 0 || ne < eq)) {
            op = ne;
            isNe = true;
        } else if (eq >= 0) {
            op = eq;
            isNe = false;
        } else {
            log.warn("response.rules.when 缺 == / != : {}", when);
            return false;
        }
        String left = TemplateResolver.render(w.substring(0, op).trim(), req);
        String right = unquote(w.substring(op + 2).trim());
        return isNe ? !left.equals(right) : left.equals(right);
    }

    private static String unquote(String s) {
        if (s.length() >= 2
                && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    /** 渲染一个 Spec（S1+S2：文本 / json 字符串值 / 头值 做 `${...}` 替换）。 */
    private static Rendered renderSpec(Spec spec, HttpRequestContext req) {
        byte[] body = new byte[0];
        String contentType = null;
        try {
            switch (spec.kind()) {
                case "text" -> {
                    body = TemplateResolver.render((String) spec.value(), req).getBytes(StandardCharsets.UTF_8);
                    contentType = "text/plain; charset=utf-8";
                }
                case "html" -> {
                    body = TemplateResolver.render((String) spec.value(), req).getBytes(StandardCharsets.UTF_8);
                    contentType = "text/html; charset=utf-8";
                }
                case "xml" -> {
                    body = TemplateResolver.render((String) spec.value(), req).getBytes(StandardCharsets.UTF_8);
                    contentType = "application/xml; charset=utf-8";
                }
                case "json" -> {
                    body = Json.MAPPER.writeValueAsBytes(TemplateResolver.renderJson(spec.value(), req));
                    contentType = "application/json; charset=utf-8";
                }
                default -> { /* 无体 */ }
            }
        } catch (Exception e) {
            log.warn("response 渲染失败，回空体: {}", e.toString());
        }
        Map<String, String> hs = new LinkedHashMap<>();
        spec.headers().forEach((k, v) -> hs.put(k, TemplateResolver.render(v, req)));
        return new Rendered(spec.status(), body, contentType, hs, spec.delayMs());
    }

    /** 从一个映射解析出 Spec（status / text|json|html|xml / headers）；`when` 等其余键忽略。 */
    private static Spec specFrom(Map<String, Object> cfg) {
        int status = 200;
        Object st = cfg.get("status");
        if (st instanceof Number n) {
            status = n.intValue();
        } else if (st != null) {
            try {
                status = Integer.parseInt(st.toString().trim());
            } catch (NumberFormatException e) {
                log.warn("response.status 非法，按 200 处理: {}", st);
            }
        }

        String kind = "";
        Object value = null;
        // **值非 null 才算声明**（`text:` 空 / `text: null` → 视为未声明 → 落下一优先级）——
        // 对齐 Go（`text != nil`）与 Rust（`Option` 的 null → None）。否则 `text: null` + `json:` 时
        // Java 出空文本体、另两端出 JSON，三端不一致。
        if (cfg.get("text") != null) {
            kind = "text";
            value = asText(cfg.get("text"));
        } else if (cfg.get("json") != null) {
            kind = "json";
            value = cfg.get("json");
        } else if (cfg.get("html") != null) {
            kind = "html";
            value = asText(cfg.get("html"));
        } else if (cfg.get("xml") != null) {
            kind = "xml";
            value = asText(cfg.get("xml"));
        }

        Map<String, String> headers = new LinkedHashMap<>();
        if (cfg.get("headers") instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    headers.put(e.getKey().toString(), e.getValue().toString());
                }
            }
        }

        // delayMs（§3.4）：模拟慢下游 / 超时；非法值按 0。
        long delayMs = 0;
        Object dl = cfg.get("delayMs");
        if (dl instanceof Number n) {
            delayMs = Math.max(0, n.longValue());
        } else if (dl != null) {
            try {
                delayMs = Math.max(0, Long.parseLong(dl.toString().trim()));
            } catch (NumberFormatException e) {
                log.warn("response.delayMs 非法，按 0 处理: {}", dl);
            }
        }
        return new Spec(status, kind, value, headers, delayMs);
    }

    private static Spec emptySpec() {
        return new Spec(200, "", null, Map.of(), 0);
    }

    /** 渲染结果（供 handler 写回）。 */
    public record Rendered(int status, byte[] body, String contentType, Map<String, String> headers, long delayMs) {}

    private static String asText(Object v) {
        return v == null ? "" : v.toString();
    }
}
