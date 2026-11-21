package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 通知渠道的公共小工具：config 存库是 JSON 字符串、对外给对象，并对敏感键掩码。 */
final class ChannelSupport {

    private static final ObjectMapper JSON = new ObjectMapper();

    private ChannelSupport() {
    }

    /** 开启状态的归一化：库里 0/1，也可能是布尔。 */
    static boolean enabled(Object value) {
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        return value instanceof Number && ((Number) value).intValue() == 1;
    }

    /** 作用域归一：只认 PROJECT，其余（含空 / 未知）一律 GLOBAL——未知值不放开成「更宽」的作用域。 */
    static String scope(Object value) {
        return value != null && "PROJECT".equalsIgnoreCase(value.toString().trim()) ? "PROJECT" : "GLOBAL";
    }

    /** 作用域取值**是否合法**（对外白名单 GLOBAL / PROJECT，大小写不敏感；缺省＝GLOBAL，合法）。 */
    static boolean validScope(Object value) {
        if (value == null) {
            return true;
        }
        String text = value.toString().trim().toUpperCase(Locale.ROOT);
        return text.isEmpty() || text.equals("GLOBAL") || text.equals("PROJECT");
    }

    /** 取正整数 id；非法 / 缺失 / ≤0 → null。 */
    static Long positiveLong(Object value) {
        if (value instanceof Number) {
            long n = ((Number) value).longValue();
            return n > 0 ? n : null;
        }
        if (value == null) {
            return null;
        }
        try {
            long n = Long.parseLong(value.toString().trim());
            return n > 0 ? n : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** 取非空文本；空 / 纯空白 → null。 */
    static String trimmedOrNull(Object value) {
        if (value == null) {
            return null;
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    /** 同名渠道数（S-173）：`excludeId` 让编辑时排除自己（新建传 0），否则「只改名」会撞自己的行。 */
    static long countName(ScriptContext ctx, String name, long excludeId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("notification.channelCreate.countName"),
                Arrays.asList(name, excludeId));
        return row == null || row.get("c") == null ? 0L : ((Number) row.get("c")).longValue();
    }

    /**
     * 渠道作用域是否命中某次投递的**载荷作用域**（S-78）。投递侧据此过滤渠道。
     *
     * <p>GLOBAL 恒命中；PROJECT 需 `project_id` 与载荷相等，且渠道 `work_type` 为空（= 该项目全部类型）
     * 或与载荷 `work_type` 相等。载荷缺作用域时 PROJECT 渠道**不命中**（宁可少发，不串项目群发）。</p>
     */
    static boolean scopeMatches(Object channelScope, Object channelProject, Object channelWork,
                                Object payloadProject, Object payloadWork) {
        if (!"PROJECT".equals(scope(channelScope))) {
            return true;
        }
        Long channelProjectId = positiveLong(channelProject);
        if (channelProjectId == null || !channelProjectId.equals(positiveLong(payloadProject))) {
            return false;
        }
        String channelWorkType = trimmedOrNull(channelWork);
        return channelWorkType == null || channelWorkType.equals(trimmedOrNull(payloadWork));
    }

    /** config 字符串 → 掩码后的对象；空/脏数据退化成空对象。 */
    static Object maskConfig(Object raw) {
        String text = raw == null ? null : raw.toString();
        if (text == null || text.trim().isEmpty()) {
            return new LinkedHashMap<String, Object>();
        }
        Object parsed;
        try {
            parsed = JSON.readValue(text, Map.class);
        } catch (Exception ignored) {
            // 存量脏数据不该让接口报错：退化成空对象
            return new LinkedHashMap<String, Object>();
        }
        return maskValue(parsed);
    }

    /** 递归掩码：键名含 secret / token / password / passwd 的值回显为 ******。 */
    static Object maskValue(Object value) {
        if (!(value instanceof Map)) {
            return value;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
            String key = entry.getKey().toString().toLowerCase(Locale.ROOT);
            boolean sensitive = key.contains("secret") || key.contains("token")
                    || key.contains("password") || key.contains("passwd");
            result.put(entry.getKey().toString(), sensitive ? "******" : maskValue(entry.getValue()));
        }
        return result;
    }

    /** 对象 → JSON 字符串（存库）。 */
    static String toJson(Object value) {
        return JSON.writeValueAsString(value);
    }

    // ---- 事件类别规则（S-78）----

    /** 请求体 `events` 字段 → 去重去空保序的类别码；非数组一律给空表（类型另由处理器判）。 */
    static List<String> codeList(Object raw) {
        if (!(raw instanceof List)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (Object item : (List<?>) raw) {
            String code = item == null ? null : item.toString().trim();
            if (code != null && !code.isEmpty() && !out.contains(code)) {
                out.add(code);
            }
        }
        return out;
    }

    /**
     * 解析并校验请求体 `events`（事件类别订阅）。
     *
     * @return {@code null}＝字段未出现（**不修改**既有规则）；否则为校验过的码列表（可为空＝清空订阅）
     * @throws IllegalArgumentException 不是数组，或含目录外的未知类别码
     */
    static List<String> parseEvents(ScriptContext ctx, Map<String, Object> body) {
        if (!body.containsKey("events")) {
            return null;
        }
        Object raw = body.get("events");
        if (raw != null && !(raw instanceof List)) {
            throw new IllegalArgumentException("事件类别必须是数组");
        }
        List<String> codes = codeList(raw);
        Set<String> known = NotifyEvents.codes(ctx);
        for (String code : codes) {
            if (!known.contains(code)) {
                throw new IllegalArgumentException("未知事件类别：" + code);
            }
        }
        return codes;
    }

    /** 渠道订阅的类别码（详情 / 编辑回显）。 */
    static List<String> rulesOf(ScriptContext ctx, long channelId) {
        List<String> codes = new ArrayList<>();
        for (Map<String, Object> row : ctx.db.list(
                ctx.sql("notification.rule.listByChannel"), Arrays.asList(channelId))) {
            if (row.get("eventCode") != null) {
                codes.add(row.get("eventCode").toString());
            }
        }
        return codes;
    }

    /** 保存订阅＝**整表替换**：先清后插（同 MonitorSave / ScenarioSave 口径）。 */
    static void saveRules(ScriptContext ctx, long channelId, List<String> codes) {
        ctx.db.execute(ctx.sql("notification.rule.deleteByChannel"), Arrays.asList(channelId));
        for (String code : codes) {
            ctx.db.insert(ctx.sql("notification.rule.insert"), Arrays.asList(channelId, code));
        }
    }

    /** 全量规则：渠道 id → 订阅类别码集合。投递侧**一次取全量**，避免逐渠道查询。 */
    static Map<Long, Set<String>> allRules(ScriptContext ctx) {
        Map<Long, Set<String>> map = new LinkedHashMap<>();
        for (Map<String, Object> row : ctx.db.list(ctx.sql("notification.rule.all"), List.of())) {
            Long channelId = positiveLong(row.get("channelId"));
            if (channelId == null || row.get("eventCode") == null) {
                continue;
            }
            map.computeIfAbsent(channelId, k -> new LinkedHashSet<>()).add(row.get("eventCode").toString());
        }
        return map;
    }

    /**
     * 事件类别规则是否命中：渠道**零订阅 = 收全部**（向后兼容，旧渠道行为不变）；有订阅 = 只收所列。
     *
     * @param subscribed 该渠道订阅的类别码（空集 / null 表示未设规则）
     * @param code       本次投递归出的类别码
     */
    static boolean ruleMatches(Set<String> subscribed, String code) {
        if (subscribed == null || subscribed.isEmpty()) {
            return true;
        }
        return code != null && subscribed.contains(code);
    }

    // ---- 外发出口（S-78 的两层过滤）----

    /**
     * 把一条消息**外发**给所有**已启用**且**作用域 ∩ 类别**命中的渠道，每个渠道落一条
     * {@code notification_record}。三个处理器（缺陷 / 性能 / 卡片）共用这一处——投递口径只此一份。
     *
     * <p>与收件人无关：渠道订阅的是**事件类别**，不关心这次有没有解析出站内收件人（认不出执行人 /
     * 名单空，都不影响外发）。载荷缺作用域时 PROJECT 渠道不命中（宁可少发，不跨项目群发）。</p>
     *
     * @param category 本次投递归出的类别码（站内偏好与渠道订阅同源）
     * @param payload  事件载荷（取作用域用：`projectId` / `workType`）
     */
    static void deliverChannels(ScriptContext ctx, String category, String message, Map<String, Object> payload) {
        Map<Long, Set<String>> rules = allRules(ctx);
        List<Map<String, Object>> channels = ctx.db.list(ctx.sql("notification.notify.channels"), List.of());
        for (Map<String, Object> channel : channels) {
            if (!scopeMatches(channel.get("scope"), channel.get("projectId"), channel.get("workType"),
                    payload.get("projectId"), payload.get("workType"))) {
                continue;
            }
            long channelId = ((Number) channel.get("id")).longValue();
            if (!ruleMatches(rules.get(channelId), category)) {
                continue;
            }
            Notifier.Result result = Notifier.send(ctx, channelId, String.valueOf(channel.get("type")),
                    channel.get("config") == null ? null : channel.get("config").toString(), message);
            String detail = result.detail() == null ? "" : result.detail();
            ctx.db.insert(ctx.sql("notification.record.insert"),
                    Arrays.asList(channelId, result.status(), message + "｜" + detail, ctx.now()));
        }
    }
}
