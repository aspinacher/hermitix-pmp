package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * M05 的**事件目录**（平台可订阅事件清单）——只读投影，不建表。
 *
 * <p><b>为什么是模块内清单而不是查别处的表</b>：事件名是「插件之间的字符串约定」（内核只投递、不解释语义），
 * 全平台没有任何一处登记它们，故「事件目录」只能是各域各自声明的并集。本模块把当前平台在发的事件列在此处，
 * 与 notification 模块的 {@code NotifyEvents} 同一套做法。</p>
 *
 * <p><b>可被 sys_config 覆盖</b>（键 {@code open.events}）：新插件发布新事件后不必等本模块改版发版，
 * 运维改一行配置即可让订阅页出现新事件类型。覆盖值是 JSON 数组 {@code [{"code","label"}]}；
 * 解析不出来就回落到内置清单（配置坏了不该让整个目录接口挂掉）。</p>
 *
 * @author aspinacher
 * @since 2026-11-28
 */
final class OpenEvents {

    /** sys_config 覆盖键（JSON 数组 {@code [{"code","label"}]}）。 */
    static final String CONFIG_KEY = "open.events";

    /**
     * 内置清单：平台当前在发的事件。
     *
     * <p>取自各域的实际发布点（delivery / project-board / spec-performance / executor）；
     * 新增事件时按「模块.对象.动作」命名追加。</p>
     */
    static final List<Map<String, String>> DEFAULTS = List.of(
            Map.of("code", "defect.changed", "label", "缺陷变更"),
            Map.of("code", "board.mention", "label", "待办被提及"),
            Map.of("code", "board.todo.changed", "label", "待办变更"),
            Map.of("code", "perf.execution.changed", "label", "压测执行变更"),
            Map.of("code", "executor.node.offline", "label", "执行节点离线"));

    private static final ObjectMapper JSON = new ObjectMapper();

    private OpenEvents() {
    }

    /**
     * 事件目录：sys_config 覆盖优先，内置清单兜底。
     *
     * @return 形如 {@code [{"code","label"}]} 的清单
     */
    static List<Map<String, String>> catalog(ScriptContext ctx) {
        Map<String, Object> row = ctx.db.one(ctx.sql("open.eventCatalog.configValue"), Arrays.asList(CONFIG_KEY));
        List<Map<String, String>> parsed = parse(row == null ? null : row.get("value"));
        return parsed.isEmpty() ? DEFAULTS : parsed;
    }

    /** 目录里的事件类型码集合（订阅创建时校验用）。 */
    static List<String> codes(ScriptContext ctx) {
        List<String> codes = new ArrayList<>();
        for (Map<String, String> entry : catalog(ctx)) {
            if (entry.get("code") != null) {
                codes.add(entry.get("code"));
            }
        }
        return codes;
    }

    /** 解析 sys_config 里的 JSON 覆盖值；非法或非数组 → 空表（调用方回落到内置清单）。 */
    private static List<Map<String, String>> parse(Object raw) {
        if (raw == null || raw.toString().trim().isEmpty()) {
            return List.of();
        }
        List<Map<String, String>> result = new ArrayList<>();
        try {
            Object decoded = JSON.readValue(raw.toString(), List.class);
            if (!(decoded instanceof List<?> entries)) {
                return List.of();
            }
            for (Object item : entries) {
                if (!(item instanceof Map<?, ?> map)) {
                    continue;
                }
                String code = map.get("code") == null ? null : map.get("code").toString().trim();
                if (code == null || code.isEmpty()) {
                    continue;
                }
                String label = map.get("label") == null ? code : map.get("label").toString().trim();
                Map<String, String> entry = new LinkedHashMap<>();
                entry.put("code", code);
                entry.put("label", label.isEmpty() ? code : label);
                result.add(entry);
            }
        } catch (Exception ignored) {
            // 配置坏了不该让目录接口整个挂掉：回落内置清单
            return List.of();
        }
        return result;
    }
}
