package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 通知**事件类别**的一处定义（S-78）。
 *
 * <p>事件类别＝「一次投递归到哪一类」的码，渠道按类别订阅（落 {@code notification_rule}）。
 * 目录只有一个来源——本类的 {@link #DEFAULTS}，可经 {@code sys_config} 键 {@link #CONFIG_KEY}
 * **外置覆盖**（JSON 数组 {@code [{"code":"...","label":"..."}]}）：外置优先、常量兜底，非法 /
 * 缺省回落内置，不在别处再抄一份（一处定义）。</p>
 *
 * <p>类别码由**已发布事件**归出：{@link #categoryOf} 把发布事件名 + 载荷映射成类别码。发布方是各业务域
 * （缺陷 / 性能 / 卡片插件），本类只认事件名与载荷，不反查业务表。</p>
 */
final class NotifyEvents {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 外置覆盖键（`sys_config`）：JSON 数组 {@code [{"code","label"}]}。 */
    static final String CONFIG_KEY = "notification.events";

    /** 内置默认目录（兜底）。 */
    static final List<Map<String, String>> DEFAULTS = List.of(
            Map.of("code", "defect.created", "label", "缺陷新建"),
            Map.of("code", "defect.transitioned", "label", "缺陷流转"),
            Map.of("code", "defect.assigned", "label", "缺陷指派"),
            Map.of("code", "board.mentioned", "label", "待办提及"),
            Map.of("code", "execution.finished", "label", "压测完成"));

    private NotifyEvents() {
    }

    /** 目录：`sys_config` 覆盖优先，非法 / 缺省回落 {@link #DEFAULTS}。 */
    static List<Map<String, String>> catalog(ScriptContext ctx) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("notification.notifier.configValue"), Arrays.asList(CONFIG_KEY));
        List<Map<String, String>> parsed = parse(row == null ? null : row.get("value"));
        return parsed.isEmpty() ? DEFAULTS : parsed;
    }

    /** 目录里的类别码集合（保存订阅时校验用）。 */
    static Set<String> codes(ScriptContext ctx) {
        Set<String> set = new LinkedHashSet<>();
        for (Map<String, String> entry : catalog(ctx)) {
            set.add(entry.get("code"));
        }
        return set;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, String>> parse(Object raw) {
        if (raw == null || raw.toString().trim().isEmpty()) {
            return List.of();
        }
        Object decoded;
        try {
            decoded = JSON.readValue(raw.toString(), List.class);
        } catch (Exception ignored) {
            return List.of();
        }
        if (!(decoded instanceof List)) {
            return List.of();
        }
        List<Map<String, String>> result = new ArrayList<>();
        for (Object item : (List<Object>) decoded) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> map = (Map<?, ?>) item;
            String code = map.get("code") == null ? null : map.get("code").toString().trim();
            if (code == null || code.isEmpty()) {
                continue;
            }
            String label = map.get("label") == null ? null : map.get("label").toString().trim();
            Map<String, String> entry = new LinkedHashMap<>();
            entry.put("code", code);
            entry.put("label", label == null || label.isEmpty() ? code : label);
            result.add(entry);
        }
        return result;
    }

    /**
     * 由**已发布事件**归出类别码。
     *
     * <ul>
     *   <li>缺陷插件 {@code defect.changed} 按载荷 {@code eventType} 分成
     *       {@code defect.created} / {@code defect.transitioned} / {@code defect.assigned}；</li>
     *   <li>性能插件 {@code perf.execution.changed} **只把「完成」（DONE / FAILED / SUCCESS）算作一个类别**
     *       {@code execution.finished}，其它状态（PENDING / RUNNING / STOPPED）**不归类别**（返回 null）；</li>
     *   <li>卡片插件 {@code board.mention}（评论里 @ 到人）恒为 {@code board.mentioned}；</li>
     *   <li>未知事件回落事件名本身（非空时）。</li>
     * </ul>
     */
    static String categoryOf(Object event, Map<String, Object> payload) {
        String name = event == null ? null : event.toString();
        if (name == null || name.isEmpty()) {
            return null;
        }
        String field = payload == null ? null : asText(payload.get("eventType"));
        if ("defect.changed".equals(name)) {
            if ("TRANSITIONED".equals(field)) {
                return "defect.transitioned";
            }
            if ("ASSIGNED".equals(field)) {
                return "defect.assigned";
            }
            return "defect.created";
        }
        if ("perf.execution.changed".equals(name)) {
            String status = payload == null ? null : asText(payload.get("status"));
            return "DONE".equals(status) || "FAILED".equals(status) || "SUCCESS".equals(status)
                    ? "execution.finished" : null;
        }
        if ("board.mention".equals(name)) {
            return "board.mentioned";
        }
        return name;
    }

    private static String asText(Object value) {
        return value == null ? null : value.toString();
    }
}
