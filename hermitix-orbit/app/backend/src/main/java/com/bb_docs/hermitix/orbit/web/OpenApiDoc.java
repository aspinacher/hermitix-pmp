package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.spi.RawResponse;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 由**实时路由表**（{@link com.bb_docs.hermitix.orbit.router.Router#describe()}）生成 **OpenAPI 3** 契约。
 *
 * <p><b>「实现即文档」</b>：契约不手抄、因此**不会漂移**——路由一改（含插件启停），导出的文档随之变化。
 * 外部系统（Postman / 网关 / SDK 生成 / 契约测试 / API diff）可直接消费标准 OpenAPI。</p>
 *
 * <p>每条路由 → 一个 operation：`tags` 取来源（内核 / 插件 id，便于按模块分组）、`security` 按匿名与否
 * 给 `bearerAuth`、路径变量 → path 参数、`description` 带所需权限点。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
public final class OpenApiDoc {

    private static final ObjectMapper JSON = new ObjectMapper();

    private OpenApiDoc() {
    }

    /** 生成 OpenAPI 3 文档对象（可序列化）。 */
    public static Map<String, Object> build(List<Map<String, Object>> routes) {
        Map<String, Object> paths = new LinkedHashMap<>();
        Set<String> tags = new LinkedHashSet<>();
        for (Map<String, Object> route : routes) {
            String path = String.valueOf(route.get("path"));
            String method = String.valueOf(route.get("method")).toLowerCase(Locale.ROOT);
            String source = String.valueOf(route.get("source"));
            Object permission = route.get("permission");
            boolean anonymous = Boolean.TRUE.equals(route.get("anonymous"));
            tags.add(source);

            Map<String, Object> operation = new LinkedHashMap<>();
            operation.put("tags", List.of(source));
            operation.put("operationId", operationId(method, path));
            operation.put("description", anonymous ? "匿名放行"
                    : (permission == null ? "登录即可" : "需要权限：" + permission));
            operation.put("security", anonymous ? List.of() : List.of(map("bearerAuth", List.of())));
            List<Map<String, Object>> parameters = pathParameters(path);
            if (!parameters.isEmpty()) {
                operation.put("parameters", parameters);
            }
            Map<String, Object> responses = new LinkedHashMap<>();
            responses.put("200", map("description", "统一信封 {code,message,data}"));
            if (!anonymous) {
                responses.put("401", map("description", "未认证"));
                responses.put("403", map("description", "缺少权限点"));
            }
            operation.put("responses", responses);

            @SuppressWarnings("unchecked")
            Map<String, Object> byMethod =
                    (Map<String, Object>) paths.computeIfAbsent(path, key -> new LinkedHashMap<String, Object>());
            byMethod.put(method, operation);
        }

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("openapi", "3.0.3");
        doc.put("info", map(
                "title", "Hermitix 平台 API",
                "version", "1.0.0",
                "description", "由运行时路由表自动导出（实现即文档）；统一信封 {code,message,data}。"));
        doc.put("paths", paths);
        doc.put("tags", tags.stream().map(name -> map("name", name)).toList());
        doc.put("components", map("securitySchemes", map("bearerAuth",
                map("type", "http", "scheme", "bearer", "bearerFormat", "JWT"))));
        return doc;
    }

    /** 有序键值对（**Map.of 的 key 顺序随 JVM 随机**——导出的 JSON 要稳定可 diff，必须用 LinkedHashMap）。 */
    static Map<String, Object> map(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            result.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return result;
    }

    /** 导出为**原始 JSON 响应**（不套平台信封——外部工具要的是标准 OpenAPI）。 */
    public static RawResponse export(List<Map<String, Object>> routes) {
        return RawResponse.json(200, JSON.writeValueAsString(build(routes)));
    }

    /** operationId：`方法_路径`（非字母数字转下划线），稳定且唯一。 */
    static String operationId(String method, String path) {
        return method + "_" + path.replaceAll("[^A-Za-z0-9]+", "_").replaceAll("^_+|_+$", "");
    }

    /** 路径里的 `{var}` → OpenAPI path 参数（一律 string）。 */
    static List<Map<String, Object>> pathParameters(String path) {
        List<Map<String, Object>> parameters = new ArrayList<>();
        for (String segment : path.split("/")) {
            if (segment.length() > 2 && segment.startsWith("{") && segment.endsWith("}")) {
                parameters.add(map(
                        "name", segment.substring(1, segment.length() - 1),
                        "in", "path",
                        "required", true,
                        "schema", map("type", "string")));
            }
        }
        return parameters;
    }
}
