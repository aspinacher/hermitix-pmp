package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 发布计划与上线检查单（LC-07，设计册 04）：发布 CRUD + 状态机 + 检查单批量落库与逐项勾选，一个 handler 分派。
 *
 * <p>路由（module.json）：GET/POST .../releases（列表/新建，新建一律 PLANNED）；
 * GET/PUT .../releases/{id}（详情带 checks 数组/状态流转）；POST .../releases/{id}/checks（批量覆盖检查项）；
 * PUT .../releases/checks/{cid}（逐项勾选留痕）；POST .../releases/{id}/finalize（检查全过→SUCCESS）。</p>
 *
 * <p>口径（设计册 §三/§六）：状态机 PLANNED→EXECUTING→SUCCESS|ROLLED_BACK，非法流转回 1001；
 * 回滚后响应带 rollbackHint 提示挂复盘（LC-10 软依赖，只提示不拦截）；finalize 只认 EXECUTING，
 * 且检查项全部 ✅ 才放行，未过项数写进 1001 的 message；❎ 必填备注——「没跑过还说上线没问题」的发布不放行。</p>
 */
public class ReleaseHandler implements ApiHandler {

    /** 检查项三组：部署前/部署中/部署后 */
    private static final Set<String> GROUPS = Set.of("PRE", "DURING", "POST");

    /** 发布四态 */
    private static final Set<String> STATUSES = Set.of("PLANNED", "EXECUTING", "SUCCESS", "ROLLED_BACK");

    /** 终态：SUCCESS / ROLLED_BACK 落定后不再流转 */
    private static final Set<String> TERMINAL = Set.of("SUCCESS", "ROLLED_BACK");

    /** result：0=未勾 1=✅通过 2=❎未过 */
    private static final Set<Integer> RESULTS = Set.of(0, 1, 2);

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String path = ctx.request.path == null ? "" : ctx.request.path;
        String cidRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("cid");
        if (cidRaw != null && !cidRaw.isBlank()) {
            // .../releases/checks/{cid}：cid 路由形状先于 {id} 判定，"checks" 不会被误当发布 id
            if (!"PUT".equals(method)) {
                return ctx.error(1001, "不支持的方法 " + method);
            }
            return updateCheck(ctx, projectId, Long.parseLong(cidRaw), body(ctx));
        }
        String idRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("id");
        if (idRaw == null || idRaw.isBlank()) {
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("release.list"), Arrays.asList(projectId)));
            }
            if ("POST".equals(method)) {
                return create(ctx, projectId, body(ctx));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        long id = Long.parseLong(idRaw);
        Map<String, Object> release = ctx.db.one(ctx.sql("release.get"), Arrays.asList(id, projectId));
        if (release == null) {
            return ctx.error(1004, "发布计划不存在");
        }
        if (path.endsWith("/checks")) {
            if (!"POST".equals(method)) {
                return ctx.error(1001, "不支持的方法 " + method);
            }
            return replaceChecks(ctx, ((Number) release.get("id")).longValue(), body(ctx));
        }
        if (path.endsWith("/finalize")) {
            if (!"POST".equals(method)) {
                return ctx.error(1001, "不支持的方法 " + method);
            }
            return finalizeRelease(ctx, projectId, release);
        }
        if ("GET".equals(method)) {
            return ctx.ok(withChecks(ctx, release));
        }
        if ("PUT".equals(method)) {
            return transition(ctx, projectId, release, body(ctx));
        }
        return ctx.error(1001, "不支持的方法 " + method);
    }

    /** 新建发布：version 必填；status 不收参，出生一律 PLANNED（与 charter/risk/change 同口径，流转只走 PUT）。 */
    private Object create(ScriptContext ctx, long projectId, Map<String, Object> body) {
        String version = text(body.get("version"));
        if (version == null || version.isBlank()) {
            return ctx.error(1001, "缺少 version（发布版本号）");
        }
        String now = ctx.now();
        long id = ctx.db.insert(ctx.sql("release.insert"), Arrays.asList(
                projectId, version,
                text(body.get("windowStart")), text(body.get("windowEnd")),
                text(body.get("scopeText")), text(body.get("rollbackPlan")),
                text(body.get("executor")), now));
        return ctx.ok(ctx.db.one(ctx.sql("release.get"), Arrays.asList(id, projectId)));
    }

    /**
     * 状态流转：PLANNED→EXECUTING→SUCCESS|ROLLED_BACK，一步一态，终态不可再动。
     * 回滚时响应带 rollbackHint（LC-10 复盘软依赖：只提示不拦截，复盘由 LC-10 域承载）。
     */
    private Object transition(ScriptContext ctx, long projectId, Map<String, Object> release, Map<String, Object> body) {
        String current = String.valueOf(release.get("status"));
        String next = upper(body.get("status"));
        if (next == null || next.isBlank()) {
            return ctx.error(1001, "缺少 status（PLANNED→EXECUTING→SUCCESS|ROLLED_BACK）");
        }
        if (!STATUSES.contains(next)) {
            return ctx.error(1001, "status 须为 PLANNED|EXECUTING|SUCCESS|ROLLED_BACK");
        }
        if (TERMINAL.contains(current)) {
            return ctx.error(1001, "发布已是终态（" + current + "），不可再流转");
        }
        boolean legal = ("PLANNED".equals(current) && "EXECUTING".equals(next))
                || ("EXECUTING".equals(current) && ("SUCCESS".equals(next) || "ROLLED_BACK".equals(next)));
        if (!legal) {
            return ctx.error(1001, "非法状态流转 " + current + " → " + next
                    + "（允许 PLANNED→EXECUTING→SUCCESS|ROLLED_BACK）");
        }
        long id = ((Number) release.get("id")).longValue();
        Object executor = body.containsKey("executor") ? text(body.get("executor")) : release.get("executor");
        ctx.db.execute(ctx.sql("release.update"), Arrays.asList(next, executor, id, projectId));
        Map<String, Object> updated = ctx.db.one(ctx.sql("release.get"), Arrays.asList(id, projectId));
        if ("ROLLED_BACK".equals(next)) {
            Map<String, Object> out = new LinkedHashMap<>(updated);
            out.put("rollbackHint", "发布已回滚：请在复盘（LC-10）登记复盘记录，避免同因复发");
            return ctx.ok(out);
        }
        return ctx.ok(updated);
    }

    /**
     * 批量覆盖检查项（先整体校验再 deleteAll + 逐条插，校验不过不动已有检查单）。
     * group 枚举 PRE|DURING|POST，itemText 必填；sort 缺省按入参顺序补位。
     */
    private Object replaceChecks(ScriptContext ctx, long releaseId, Map<String, Object> body) {
        List<?> checks = checksOf(body);
        List<List<Object>> rows = new ArrayList<>();
        int index = 0;
        for (Object item : checks) {
            if (!(item instanceof Map)) {
                return ctx.error(1001, "checks 须为对象数组（group/itemText/sort）");
            }
            Map<?, ?> one = (Map<?, ?>) item;
            String group = upper(one.get("group"));
            if (!GROUPS.contains(group)) {
                return ctx.error(1001, "group 须为 PRE|DURING|POST");
            }
            String itemText = text(one.get("itemText"));
            if (itemText == null || itemText.isBlank()) {
                return ctx.error(1001, "检查项 itemText 不能为空");
            }
            int sort = one.get("sort") instanceof Number number ? number.intValue() : index;
            rows.add(Arrays.asList(releaseId, group, itemText, sort));
            index++;
        }
        ctx.db.execute(ctx.sql("releaseCheck.deleteAll"), Arrays.asList(releaseId));
        for (List<Object> row : rows) {
            ctx.db.insert(ctx.sql("releaseCheck.insert"), row);
        }
        return ctx.ok(ctx.db.list(ctx.sql("releaseCheck.list"), Arrays.asList(releaseId)));
    }

    /**
     * 逐项勾选：result 0|1|2；❎（2）必填备注（设计册 §三边界）；勾选即留痕 done_by/done_at。
     * 归属校验：检查项必须挂在本项目的发布下，跨项目的 cid 一律「不存在」。
     */
    private Object updateCheck(ScriptContext ctx, long projectId, long cid, Map<String, Object> body) {
        Map<String, Object> check = ctx.db.one(ctx.sql("releaseCheck.get"), Arrays.asList(cid));
        if (check == null) {
            return ctx.error(1004, "检查项不存在");
        }
        long releaseId = ((Number) check.get("releaseId")).longValue();
        if (ctx.db.one(ctx.sql("release.get"), Arrays.asList(releaseId, projectId)) == null) {
            return ctx.error(1004, "检查项不存在");
        }
        int result = intOf(body.get("result"), -1);
        if (!RESULTS.contains(result)) {
            return ctx.error(1001, "result 须为 0|1|2（0=未勾 1=✅ 2=❎）");
        }
        String note = body.containsKey("note") ? text(body.get("note")) : text(check.get("note"));
        if (result == 2 && (note == null || note.isBlank())) {
            return ctx.error(1001, "❎ 未通过必须填写 note（备注）——未过原因必须留痕");
        }
        String doneBy = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
        ctx.db.execute(ctx.sql("releaseCheck.update"),
                Arrays.asList(doneBy, ctx.now(), result, note, cid, releaseId));
        return ctx.ok(ctx.db.one(ctx.sql("releaseCheck.get"), Arrays.asList(cid)));
    }

    /**
     * finalize：仅 EXECUTING 可收口（PLANNED 直接收口回 1001），检查项全部 result=1 才放行，
     * 未过项数写进 message（设计册 §六边界：未全过时列明未过项）。
     */
    private Object finalizeRelease(ScriptContext ctx, long projectId, Map<String, Object> release) {
        String current = String.valueOf(release.get("status"));
        if (!"EXECUTING".equals(current)) {
            return ctx.error(1001, "仅 EXECUTING 状态可 finalize（当前 " + current + "）——请先开始执行发布");
        }
        long id = ((Number) release.get("id")).longValue();
        Map<String, Object> pending = ctx.db.one(ctx.sql("releaseCheck.countPending"), Arrays.asList(id));
        long pendingCount = pending == null ? 0 : ((Number) pending.get("pending")).longValue();
        if (pendingCount > 0) {
            return ctx.error(1001, "存在 " + pendingCount + " 项检查未全部通过（仅 ✅ 可 finalize）——先逐项勾完检查单");
        }
        ctx.db.execute(ctx.sql("release.update"), Arrays.asList("SUCCESS", release.get("executor"), id, projectId));
        return ctx.ok(withChecks(ctx, ctx.db.one(ctx.sql("release.get"), Arrays.asList(id, projectId))));
    }

    /** 详情/收口响应带上 checks 数组（按 PRE→DURING→POST 分组序）。 */
    private static Object withChecks(ScriptContext ctx, Map<String, Object> release) {
        Map<String, Object> out = new LinkedHashMap<>(release);
        out.put("checks", ctx.db.list(ctx.sql("releaseCheck.list"),
                Arrays.asList(((Number) release.get("id")).longValue())));
        return out;
    }

    private static List<?> checksOf(Map<String, Object> body) {
        Object raw = body.get("checks");
        return raw instanceof List ? (List<?>) raw : List.of();
    }

    private static int intOf(Object v, int fallback) {
        if (v instanceof Number number) {
            return number.intValue();
        }
        if (v instanceof String s && s.trim().matches("-?\\d+")) {
            return Integer.parseInt(s.trim());
        }
        return fallback;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static String upper(Object v) {
        return v == null ? null : String.valueOf(v).trim().toUpperCase(Locale.ROOT);
    }

    private static Map<String, Object> body(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        return body == null ? Map.of() : body;
    }
}
