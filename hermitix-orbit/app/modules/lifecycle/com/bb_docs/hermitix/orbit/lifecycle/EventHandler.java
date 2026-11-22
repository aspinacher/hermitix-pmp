package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 运维事件（LC-08，设计册 09）：事件登记 + 节点流转，一个 handler 按 method + 路径形状分派。
 *
 * <p>路由（module.json）：GET/POST .../events（列表/登记，EVT-序编号自动生成，级别默认 P3，
 * found_at 默认登记当下）；GET .../events/{id}（详情，附 computed 字段 respondMinutes 响应时长）；
 * POST .../events/{id}/transition（节点流转 RESPOND|RESOLVE|REVIEW）。</p>
 *
 * <p>状态机（设计册 §二）：FOUND → RESPONDING → RESOLVED → REVIEWED。流转由三条专用 SQL 键
 * （event.mark*，where 带前态守卫）落库保证——与 ChangeHandler 同款口径：handler 先查给
 * 友好报错（1001「状态已流转」），SQL 守卫兜底并发，rows==0 同样回 1001。
 * 解决必填根因摘要（设计册 §三）。</p>
 */
public class EventHandler implements ApiHandler {

    private static final Set<String> LEVELS = Set.of("P1", "P2", "P3", "P4");
    private static final Set<String> ACTIONS = Set.of("RESPOND", "RESOLVE", "REVIEW");

    private static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String idRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("id");
        boolean hasId = idRaw != null && !idRaw.isBlank();
        boolean transitionPath = ctx.request.path != null && ctx.request.path.endsWith("/transition");

        if (!hasId) {
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("event.list"), Arrays.asList(projectId)));
            }
            if ("POST".equals(method)) {
                return create(ctx, projectId, body(ctx));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        long id = Long.parseLong(idRaw);
        Map<String, Object> event = ctx.db.one(ctx.sql("event.get"), Arrays.asList(id, projectId));
        if (event == null) {
            return ctx.error(1004, "事件不存在");
        }
        if (transitionPath) {
            if ("POST".equals(method)) {
                return transition(ctx, projectId, id, event, body(ctx));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        if ("GET".equals(method)) {
            return ctx.ok(withComputed(event));
        }
        return ctx.error(1001, "不支持的方法 " + method);
    }

    private Object create(ScriptContext ctx, long projectId, Map<String, Object> body) {
        String title = text(body.get("title"));
        if (title == null || title.isBlank()) {
            return ctx.error(1001, "缺少 title");
        }
        // 级别不传默认 P3（设计册 §四）；显式传值必须合法
        String level = upper(body.get("level"));
        if (level == null || level.isBlank()) {
            level = "P3";
        }
        if (!LEVELS.contains(level)) {
            return ctx.error(1001, "level 须为 P1|P2|P3|P4");
        }
        Map<String, Object> next = ctx.db.one(ctx.sql("event.nextCode"), Arrays.asList(projectId));
        long seq = next == null || next.get("next") == null ? 1L : ((Number) next.get("next")).longValue();
        String code = "EVT-" + seq;
        String now = ctx.now();
        // 发现时间默认登记当下；可显式补录历史发现时间（datetime 全值列，直接透传）
        String foundAt = text(body.get("foundAt"));
        if (foundAt == null || foundAt.isBlank()) {
            foundAt = now;
        }
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(code);
        params.add(title);
        params.add(level);
        params.add(foundAt);
        params.add(text(body.get("dutyMember")));
        params.add(text(body.get("alertRef")));
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(now);
        long id = ctx.db.insert(ctx.sql("event.insert"), params);
        return ctx.ok(withComputed(ctx.db.one(ctx.sql("event.get"), Arrays.asList(id, projectId))));
    }

    private Object transition(ScriptContext ctx, long projectId, long id,
                              Map<String, Object> event, Map<String, Object> body) {
        String action = upper(body.get("action"));
        if (action == null || action.isBlank()) {
            return ctx.error(1001, "缺少 action");
        }
        if (!ACTIONS.contains(action)) {
            return ctx.error(1001, "action 须为 RESPOND|RESOLVE|REVIEW");
        }
        // 设计册 §三：解决必填根因摘要——缺失直接拒，不带状态走
        String rootCause = null;
        if ("RESOLVE".equals(action)) {
            rootCause = text(body.get("rootCause"));
            if (rootCause == null || rootCause.isBlank()) {
                return ctx.error(1001, "解决必填根因摘要 rootCause");
            }
        }
        // 友好预检（与 ChangeHandler 同款）：当前必须停在流转前态
        String expected = switch (action) {
            case "RESPOND" -> "FOUND";
            case "RESOLVE" -> "RESPONDING";
            default -> "RESOLVED";
        };
        if (!expected.equals(String.valueOf(event.get("status")))) {
            return ctx.error(1001, "状态已流转，当前 " + event.get("status") + " 不可 " + action);
        }
        String now = ctx.now();
        int rows = switch (action) {
            case "RESPOND" -> ctx.db.execute(ctx.sql("event.markResponded"), Arrays.asList(now, id));
            case "RESOLVE" -> ctx.db.execute(ctx.sql("event.markResolved"), Arrays.asList(now, rootCause, id));
            default -> ctx.db.execute(ctx.sql("event.markReviewed"), Arrays.asList(id));
        };
        // SQL 守卫兜底并发：预检之后被人抢先流转，这里落空
        if (rows == 0) {
            return ctx.error(1001, "状态已流转，操作未生效");
        }
        return ctx.ok(withComputed(ctx.db.one(ctx.sql("event.get"), Arrays.asList(id, projectId))));
    }

    /**
     * computed 字段：响应时长 respondMinutes（设计册 §三）——found_at 到 responded_at 的分钟数，
     * 未响应为 null（P1 超时标红由前端按 foundAt 自算，见设计册 §六边界）。
     */
    private static Map<String, Object> withComputed(Map<String, Object> event) {
        Map<String, Object> out = new java.util.LinkedHashMap<>(event);
        out.put("respondMinutes", respondMinutes(event.get("foundAt"), event.get("respondedAt")));
        return out;
    }

    private static Long respondMinutes(Object foundAt, Object respondedAt) {
        LocalDateTime found = toDateTime(foundAt);
        LocalDateTime responded = toDateTime(respondedAt);
        if (found == null || responded == null) {
            return null;
        }
        return Duration.between(found, responded).toMinutes();
    }

    /** datetime 列值归一（JDBC 一般给 Timestamp；容错 LocalDateTime / 字符串），解析不了返回 null。 */
    private static LocalDateTime toDateTime(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime();
        }
        if (v instanceof LocalDateTime dt) {
            return dt;
        }
        String s = String.valueOf(v).trim().replace('T', ' ');
        if (s.length() > 19) {
            s = s.substring(0, 19);
        }
        try {
            return LocalDateTime.parse(s, DATETIME);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static Map<String, Object> body(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        return body == null ? Map.of() : body;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static String upper(Object v) {
        return v == null ? null : String.valueOf(v).trim().toUpperCase(Locale.ROOT);
    }
}
