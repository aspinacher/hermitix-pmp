package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **统一资源 API**（S-309 推翻式重构 R1）：`/api/v1/ops/resources/{plural}` 与
 * `/api/v1/ops/resources/{plural}/{name}`——「一切皆资源」的统一读写面。
 *
 * <p>`{plural}` 由 **kind 注册表**（ops_resource_kind）反查 kind；注册表里没有 = 404
 * （CRD 式扩展：新种类 = 注册表加一行，本处理器零改动）。LIST 支持
 * `?labelSelector=k=v,k2=v2`（全匹配，K8s 语义子集）。</p>
 *
 * <p>POST 创建（spec 必填；status 缺省 {"phase":"Pending"}）；PATCH/PUT 覆盖
 * spec/labels/annotations/status 且 generation 自增；DELETE 物理删。请求体即资源对象：
 * `{name, labels, annotations, spec, status}`（labels/spec/status 传对象，后端序列化成 JSON 存）。</p>
 */
public class OpsResourceHandler implements ApiHandler {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public Object handle(ScriptContext ctx) {
        String plural = ctx.request.pathVar("plural");
        if (plural == null || plural.isBlank()) {
            // 无 plural：回 kind 注册表（资源种类清单）
            return ctx.ok(ctx.db.list(ctx.sql("ops.resource.kindList")));
        }
        Map<String, Object> kindRow = ctx.db.one(ctx.sql("ops.resource.kindByPlural"), List.of(plural));
        if (kindRow == null) {
            return ctx.error(1004, "资源种类未注册：" + plural);
        }
        String kind = String.valueOf(kindRow.get("kind"));
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        String name = ctx.request.pathVar("name");

        if ("GET".equals(method)) {
            if (name == null || name.isBlank()) {
                // S-309 R5-2：内置动作的种入副作用随旧 GET /ops/actions 端点迁到这里——
                // 挡板/引擎内置动作是平台自有内容，清场后首个读者负责幂等补齐。
                if ("ActionTemplate".equals(kind)) {
                    OpsActionHandler.seedBuiltinActions(ctx);
                }
                List<Map<String, Object>> rows = ctx.db.list(ctx.sql("ops.resource.byKind"), List.of(kind));
                String selector = ctx.request.param("labelSelector");
                return ctx.ok(selector == null || selector.isBlank() ? rows : matchLabels(rows, selector));
            }
            Map<String, Object> row = ctx.db.one(ctx.sql("ops.resource.byName"), Arrays.asList(kind, name));
            return row == null ? ctx.error(1004, kind + "/" + name + " 不存在") : ctx.ok(row);
        }
        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String newName = OpsSupport.text(body == null ? null : body.get("name"));
            if (newName == null || newName.isBlank()) {
                return ctx.error(1001, "缺少 name");
            }
            if (ctx.db.one(ctx.sql("ops.resource.byName"), Arrays.asList(kind, newName)) != null) {
                return ctx.error(1001, kind + "/" + newName + " 已存在");
            }
            long id = ctx.db.insert(ctx.sql("ops.resource.insert"), Arrays.asList(
                    kind, newName,
                    OpsSupport.nonEmpty(body == null ? null : body.get("namespace"), "default"),
                    jsonOrNull(body == null ? null : body.get("labels")),
                    jsonOrNull(body == null ? null : body.get("annotations")),
                    jsonOrNull(body == null ? null : body.get("spec")),
                    body != null && body.get("status") != null
                            ? jsonOrNull(body.get("status")) : "{\"phase\":\"Pending\"}",
                    ctx.user == null ? null : ctx.user.get("username"), ctx.now(), ctx.now()));
            return ctx.ok(ctx.db.one(ctx.sql("ops.resource.byId"), List.of(id)));
        }
        if ("PATCH".equals(method) || "PUT".equals(method)) {
            if (name == null || name.isBlank()) {
                return ctx.error(1001, "缺少 name");
            }
            Map<String, Object> body = ctx.request.body();
            Map<String, Object> current = ctx.db.one(ctx.sql("ops.resource.byName"), Arrays.asList(kind, name));
            if (current == null) {
                return ctx.error(1004, kind + "/" + name + " 不存在");
            }
            ctx.db.execute(ctx.sql("ops.resource.update"), Arrays.asList(
                    jsonOrExisting(body == null ? null : body.get("labels"), current.get("labels")),
                    jsonOrExisting(body == null ? null : body.get("annotations"), current.get("annotations")),
                    jsonOrExisting(body == null ? null : body.get("spec"), current.get("spec")),
                    jsonOrExisting(body == null ? null : body.get("status"), current.get("status")),
                    ctx.now(), kind, name, OpsSupport.nonEmpty(current.get("namespace"), "default")));
            return ctx.ok(ctx.db.one(ctx.sql("ops.resource.byName"), Arrays.asList(kind, name)));
        }
        if ("DELETE".equals(method)) {
            if (name == null || name.isBlank()) {
                return ctx.error(1001, "缺少 name");
            }
            Map<String, Object> row = ctx.db.one(ctx.sql("ops.resource.byName"), Arrays.asList(kind, name));
            if (row == null) {
                return ctx.error(1004, kind + "/" + name + " 不存在");
            }
            ctx.db.execute(ctx.sql("ops.resource.delete"),
                    Arrays.asList(kind, name, OpsSupport.nonEmpty(row.get("namespace"), "default")));
            return ctx.ok(Map.of("deleted", true));
        }
        return ctx.error(1005, "不支持的方法：" + method);
    }

    /** labelSelector（k=v[,k2=v2] 全匹配）——labels 存 JSON 文本，逐行反解后比对（首版内存过滤）。 */
    private static List<Map<String, Object>> matchLabels(List<Map<String, Object>> rows, String selector) {
        Map<String, String> want = new LinkedHashMap<>();
        for (String pair : selector.split(",")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                want.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<?, ?> labels = parse(row.get("labels"));
            boolean all = true;
            for (Map.Entry<String, String> e : want.entrySet()) {
                if (!String.valueOf(labels.get(e.getKey())).equals(e.getValue())) {
                    all = false;
                    break;
                }
            }
            if (all) {
                out.add(row);
            }
        }
        return out;
    }

    /** 对象→JSON 文本（null/空对象按 null 存，读侧当「没设」）。 */
    private static String jsonOrNull(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String s) {
            return s.isBlank() ? null : s;
        }
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            return null;
        }
    }

    /** PATCH 语义：没给（null）= 保留现值；给了（含空对象）= 覆盖。
     *  H2 的 json 列读回是 byte[]——现值回写前还原成文本（MySQL 读回字符串，两种都认）。 */
    private static String jsonOrExisting(Object given, Object existing) {
        if (given != null) {
            return jsonOrNull(given);
        }
        if (existing instanceof byte[] bytes) {
            return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        }
        return existing == null ? null : existing.toString();
    }

    private static Map<?, ?> parse(Object json) {
        if (json instanceof Map<?, ?> m) {
            return m;
        }
        if (json instanceof byte[] bytes) {
            json = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        }
        try {
            // S-316：JSON 文本 "null"（labels 为 NULL 的行）readValue 回 null——直接返回会让
            // matchLabels 的 labels.get 抛 NPE；按「没设」回落空表（K8s 语义：无标签不匹配选择器）。
            Object parsed = JSON.readValue(String.valueOf(json), Map.class);
            return parsed instanceof Map<?, ?> map ? map : Map.of();
        } catch (Exception e) {
            return Map.of();
        }
    }
}
