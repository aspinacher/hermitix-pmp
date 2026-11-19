package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * **JMX 脚本确认表**（`GET` / `POST .../scenarios/{id}/script-checklist`，`view` / `manage`）。
 *
 * <p>`GET` 解析脚本，产出**确认项矩阵**：线程组 / 参数化 / 关联 / 断言 / 集合点 / 思考时间 / 事务控制器 /
 * 连接复用 / 结果监听器——每项给出**自动判定**（是否检出）与**证据**（命中的元件名），并**并上人工复核**
 * （`perf_script_check`，每场景每项一行）。`POST` 存人工复核（`{items:[{key,satisfied,note}]}`）。</p>
 *
 * <p>自动判定只是**提示**——最终以人工复核为准（复核过则用复核值，否则用自动判定值）。</p>
 */
public class ScriptChecklist implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
            return save(ctx, scenarioId);
        }

        String xml = JmxSource.read(ctx, scenarioId, projectId, workType);
        List<Map<String, Object>> flat = new ArrayList<>();
        if (xml != null) {
            try {
                flatten(JmxElements.tree(xml), flat);
            } catch (Exception ex) {
                return ctx.error(1006, "解析脚本失败：" + ex.getMessage());
            }
        }
        Map<String, Map<String, Object>> reviews = reviews(ctx, scenarioId);

        List<Map<String, Object>> items = new ArrayList<>();
        items.add(item("threadGroups", "线程组（参与压测）", "至少一个线程组",
                evidence(flat, type -> type.contains("ThreadGroup")), reviews));
        items.add(item("parameterized", "参数化（CSV / 函数）", "CSV 数据文件或 `${__}` 函数",
                xml != null && xml.contains("${__") ? List.of("脚本内含 ${__} 函数")
                        : evidence(flat, type -> type.equals("CSVDataSet")), reviews));
        items.add(item("correlation", "关联（正则 / JSON 提取）", "正则提取器或 JSON 提取器",
                evidence(flat, type -> type.equals("RegexExtractor") || type.equals("JSONPostProcessor")), reviews));
        items.add(item("assertion", "断言（响应断言）", "任一断言元件",
                evidence(flat, type -> type.endsWith("Assertion")), reviews));
        items.add(item("sync", "集合点（同步定时器）", "Synchronizing Timer",
                evidence(flat, type -> type.equals("SynchronizingTimer")), reviews));
        items.add(item("thinkTime", "思考时间（定时器）", "任一 Timer 元件",
                evidence(flat, type -> type.endsWith("Timer") && !type.equals("SynchronizingTimer")
                        && !type.equals("ConstantThroughputTimer")), reviews));
        items.add(item("transaction", "事务控制器（交易占比）", "Transaction Controller",
                evidence(flat, type -> type.equals("TransactionController")), reviews));
        items.add(item("keepAlive", "连接复用（Keep-Alive）", "HTTP 取样器启用 keep-alive",
                xml != null && xml.contains("use_keepalive\">true") ? List.of("HTTP 取样器 keepAlive=true") : List.of(),
                reviews));
        items.add(item("listener", "结果监听器", "结果收集器或后端监听器",
                evidence(flat, type -> type.equals("ResultCollector") || type.equals("BackendListener")), reviews));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("hasScript", xml != null);
        return ctx.ok(result);
    }

    private Object save(ScriptContext ctx, long scenarioId) {
        Object raw = ctx.request.body().get("items");
        if (!(raw instanceof List)) {
            return ctx.error(1001, "请给出复核项（items）");
        }
        String reviewer = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
        String now = ctx.now();
        int updated = 0;
        for (Object rowObj : (List<?>) raw) {
            if (!(rowObj instanceof Map)) {
                continue;
            }
            Map<?, ?> row = (Map<?, ?>) rowObj;
            Object keyObj = row.get("key");
            if (keyObj == null || keyObj.toString().trim().isEmpty()) {
                continue;
            }
            String key = keyObj.toString().trim();
            int satisfied = PerfSupport.truthy(row.get("satisfied"), false) ? 1 : 0;
            String note = PerfSupport.text(row.get("note"), null);
            int changed = ctx.db.execute(ctx.sql("spec-performance.scriptCheck.update"),
                    Arrays.asList(satisfied, note, reviewer, now, scenarioId, key));
            if (changed == 0) {
                ctx.db.insert(ctx.sql("spec-performance.scriptCheck.insert"),
                        Arrays.asList(scenarioId, key, satisfied, note, reviewer, now));
            }
            updated++;
        }
        return ctx.ok(Map.of("updated", updated));
    }

    @SuppressWarnings("unchecked")
    private static void flatten(List<Map<String, Object>> nodes, List<Map<String, Object>> out) {
        for (Map<String, Object> node : nodes) {
            out.add(node);
            Object children = node.get("children");
            if (children instanceof List) {
                flatten((List<Map<String, Object>>) children, out);
            }
        }
    }

    private static List<String> evidence(List<Map<String, Object>> flat, Predicate<String> typeMatch) {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> node : flat) {
            String type = node.get("type") == null ? "" : node.get("type").toString();
            if (typeMatch.test(type)) {
                names.add(node.get("name") == null ? type : node.get("name").toString());
            }
        }
        return names;
    }

    private static Map<String, Map<String, Object>> reviews(ScriptContext ctx, long scenarioId) {
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> row : ctx.db.list(
                ctx.sql("spec-performance.scriptCheck.list"),
                Arrays.asList(scenarioId))) {
            byKey.put(String.valueOf(row.get("itemKey")), row);
        }
        return byKey;
    }

    private static Map<String, Object> item(String key, String label, String desc, List<String> evidence,
            Map<String, Map<String, Object>> reviews) {
        boolean auto = !evidence.isEmpty();
        Map<String, Object> review = reviews.get(key);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("key", key);
        result.put("label", label);
        result.put("desc", desc);
        result.put("autoSatisfied", auto);
        result.put("evidence", evidence.size() > 5 ? evidence.subList(0, 5) : evidence);
        result.put("reviewed", review != null);
        result.put("satisfied", review != null ? PerfSupport.truthy(review.get("satisfied"), false) : auto);
        result.put("note", review == null ? null : review.get("note"));
        return result;
    }
}
