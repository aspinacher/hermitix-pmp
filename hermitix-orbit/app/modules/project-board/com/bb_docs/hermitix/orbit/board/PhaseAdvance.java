package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * **项目阶段推进 / 回退**（阶段条上的两个动作，T-8）——{@code POST .../phases/{id}/advance}
 * 与 {@code .../rollback}（需 {@code project:configure}）。
 *
 * <p>状态机：{@code PENDING ──advance──> ACTIVE ──advance──> DONE}。推进一个阶段 = 把它置
 * DONE（补 {@code actual_end}）、把**后继**阶段置 ACTIVE（补 {@code actual_start}）；
 * 回退是它的逆操作（当前置回 ACTIVE、后继退回 PENDING，并清掉当前刚才写的实际完成时间）。</p>
 *
 * <p><b>为什么推进不判阶段门</b>：按设计，门禁落在**计划 › 流程视图**（按工作类型启用，
 * 见 {@code 08_设计文档/04_页面设计.md} 页 12 / S-55）；项目级阶段条只回答「现在走到哪」，
 * 故这里只做状态迁移、不判条件——判定与拦截归流程视图那一层。</p>
 *
 * <p>两条路由共用一个处理器：{@code ServerRequest.path} 以 {@code /rollback} 结尾即回退，
 * 否则推进——差别只在一个方向，拆成两个类反而把同一份定位逻辑抄两遍。</p>
 */
public class PhaseAdvance implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long id = ctx.pathId();
        Map<String, Object> current = ctx.db.one(ctx.sql("project-board.phase.get"),
                Arrays.asList(id, projectId));
        if (current == null) {
            return ctx.error(1004, "阶段不存在");
        }
        boolean rollback = ctx.request.path != null && ctx.request.path.endsWith("/rollback");
        return rollback ? rollback(ctx, projectId, current) : advance(ctx, projectId, current);
    }

    private Object advance(ScriptContext ctx, long projectId, Map<String, Object> current) {
        long id = number(current, "id");
        if ("DONE".equals(String.valueOf(current.get("status")))) {
            return ctx.error(1005, "该阶段已完成，无需再推进");
        }
        String now = ctx.now();
        ctx.db.execute(ctx.sql("project-board.phase.markDone"), Arrays.asList(now, now, id, projectId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", "DONE");
        Map<String, Object> next = nextOf(ctx, projectId, current);
        if (next != null) {
            long nextId = number(next, "id");
            ctx.db.execute(ctx.sql("project-board.phase.markActive"), Arrays.asList(now, now, nextId, projectId));
            result.put("nextId", nextId);
            result.put("nextStatus", "ACTIVE");
        }
        return ctx.ok(result);
    }

    private Object rollback(ScriptContext ctx, long projectId, Map<String, Object> current) {
        long id = number(current, "id");
        if (!"DONE".equals(String.valueOf(current.get("status")))) {
            return ctx.error(1005, "该阶段尚未完成，无法回退");
        }
        String now = ctx.now();
        // 先清掉推进时写的实际完成时间，再置回 ACTIVE（markActive 的 actual_start 不覆盖，
        // 故首次进入的时间得以保留）。
        ctx.db.execute(ctx.sql("project-board.phase.clearActualEnd"), Arrays.asList(now, id, projectId));
        ctx.db.execute(ctx.sql("project-board.phase.markActive"), Arrays.asList(now, now, id, projectId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", "ACTIVE");
        Map<String, Object> next = nextOf(ctx, projectId, current);
        if (next != null && !"PENDING".equals(String.valueOf(next.get("status")))) {
            long nextId = number(next, "id");
            ctx.db.execute(ctx.sql("project-board.phase.markPending"), Arrays.asList(now, nextId, projectId));
            result.put("nextId", nextId);
            result.put("nextStatus", "PENDING");
        }
        return ctx.ok(result);
    }

    /** 当前阶段之后的第一段（按 order_index）；已是最后一段则 null（推进只置 DONE）。 */
    private Map<String, Object> nextOf(ScriptContext ctx, long projectId, Map<String, Object> current) {
        int orderIndex = current.get("orderIndex") instanceof Number n ? n.intValue() : 0;
        return ctx.db.one(ctx.sql("project-board.phase.nextByOrder"), Arrays.asList(projectId, orderIndex));
    }

    private long number(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).longValue();
    }
}
