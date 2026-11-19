package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **监控拓扑**（S-198）：被测系统的多级树——**系统 → 模块 → 子模块 → … → 主机**，任意深度。
 *
 * <p>`GET .../monitor-topology` 取**全树**（扁平行带 `parentId`，前端拼树）/ `POST` 建节点 /
 * `PUT .../{id}` 改节点 / `DELETE .../{id}` 删节点。取代 S-134 的扁平「监控组」与更早的平铺
 * `perf_monitor` / 按场景 `perf_monitor_node`。</p>
 *
 * <p>**为何增量 CRUD 而非整表替换**：拓扑是**长期结构**、不是每次重传的清单——id 必须稳定，
 * 场景才能按**节点 id** 绑定（{@link PerfSceneHandler} 的 `monitorNodeId`）。删除有**两道闸**：
 * 尚有子节点 / 被场景绑定 → 禁删（1007，不可逆动作要挡）。</p>
 */
public class MonitorTopologyHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String path = ctx.request.path == null ? "" : ctx.request.path;
        boolean hasId = path.matches(".*/\\d+$");
        if ("GET".equals(method)) {
            return list(ctx);
        }
        if ("DELETE".equals(method)) {
            return remove(ctx);
        }
        return hasId ? update(ctx) : create(ctx);
    }

    /** 全树（扁平行，前端按 `parentId` 拼）——工作空间级，本项目所有场景共用。 */
    private Object list(ScriptContext ctx) {
        return ctx.ok(ctx.db.list(ctx.sql("spec-performance.monitorTopology.list"),
                Arrays.asList(ctx.requireProjectId(), ctx.requireWorkType())));
    }

    private Object create(ScriptContext ctx) {
        String name = name(ctx);
        if (name == null) {
            return ctx.error(1001, "节点名称不能为空");
        }
        Map<String, Object> body = ctx.request.body();
        Long parentId = PerfSupport.asLong(body.get("parentId"));
        Object bad = checkParent(ctx, parentId, null);
        if (bad != null) {
            return bad;
        }
        if (countName(ctx, parentId, name, 0L) > 0) {
            return ctx.error(1005, "同一父节点下已有同名节点：" + name + "（换个名）");
        }
        String now = ctx.now();
        long id = ctx.db.insert(ctx.sql("spec-performance.monitorTopology.insert"),
                Arrays.asList(ctx.requireProjectId(), ctx.requireWorkType(), parentId,
                        kind(body), name, PerfSupport.text(body.get("description"), null),
                        order(body), PerfSupport.text(body.get("ip"), null),
                        PerfSupport.asInt(body.get("port")), PerfSupport.text(body.get("method"), null),
                        PerfSupport.text(body.get("metricUrl"), null), PerfSupport.text(body.get("logPath"), null),
                        now, now));
        return ctx.ok(Map.of("id", id));
    }

    private Object update(ScriptContext ctx) {
        long id = ctx.pathId();
        if (!exists(ctx, id)) {
            return ctx.error(1004, "节点不存在");
        }
        String name = name(ctx);
        if (name == null) {
            return ctx.error(1001, "节点名称不能为空");
        }
        Map<String, Object> body = ctx.request.body();
        Long parentId = PerfSupport.asLong(body.get("parentId"));
        Object bad = checkParent(ctx, parentId, id);
        if (bad != null) {
            return bad;
        }
        if (countName(ctx, parentId, name, id) > 0) {
            return ctx.error(1005, "同一父节点下已有同名节点：" + name);
        }
        ctx.db.execute(ctx.sql("spec-performance.monitorTopology.update"),
                Arrays.asList(parentId, kind(body), name, PerfSupport.text(body.get("description"), null),
                        order(body), PerfSupport.text(body.get("ip"), null),
                        PerfSupport.asInt(body.get("port")), PerfSupport.text(body.get("method"), null),
                        PerfSupport.text(body.get("metricUrl"), null), PerfSupport.text(body.get("logPath"), null),
                        ctx.now(), id, ctx.requireProjectId(), ctx.requireWorkType()));
        return ctx.ok(Map.of("id", id));
    }

    /** 删除：尚有子节点 / 被场景绑定 → 禁删（不可逆动作要挡）。 */
    private Object remove(ScriptContext ctx) {
        long id = ctx.pathId();
        if (!exists(ctx, id)) {
            return ctx.error(1004, "节点不存在");
        }
        int children = count(ctx, "spec-performance.monitorTopology.childCount", id);
        if (children > 0) {
            return ctx.error(1007, "该节点下还有 " + children + " 个子节点，请先删除子节点");
        }
        int refs = count(ctx, "spec-performance.monitorTopology.refCount", id);
        if (refs > 0) {
            return ctx.error(1007, "该节点被 " + refs + " 个场景绑定，请先解绑再删除");
        }
        ctx.db.execute(ctx.sql("spec-performance.monitorTopology.delete"),
                Arrays.asList(id, ctx.requireProjectId(), ctx.requireWorkType()));
        return ctx.ok(Map.of("deleted", true));
    }

    /**
     * 校验父节点：必须在本工作空间内（非 0 = 顶层）；不能是自己；不能挂到自己的**后代**下（成环）。
     * 返回错误信封，通过则返回 null。
     */
    private Object checkParent(ScriptContext ctx, Long parentId, Long selfId) {
        if (parentId == null) {
            return null;
        }
        if (!exists(ctx, parentId)) {
            return ctx.error(1004, "父节点不存在");
        }
        if (selfId != null) {
            // 沿 parentId 上溯，若碰到 selfId 就是把 selfId 挂到了自己的后代下——成环，拒
            Long cursor = parentId;
            int guard = 0;
            while (cursor != null && guard++ < 1000) {
                if (cursor.equals(selfId)) {
                    return ctx.error(1006, "不能把节点挂到它自己的下级");
                }
                Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.monitorTopology.get"),
                        Arrays.asList(cursor, ctx.requireProjectId(), ctx.requireWorkType()));
                cursor = row == null ? null : PerfSupport.asLong(row.get("parentId"));
            }
        }
        return null;
    }

    /** 节点类型标签（数据化）：空回落 MODULE——「模块」是最中性的缺省层级。 */
    private static String kind(Map<String, Object> body) {
        String value = PerfSupport.text(body.get("kind"), null);
        return value == null || value.isBlank() ? "MODULE" : value.trim();
    }

    private static int order(Map<String, Object> body) {
        Integer value = PerfSupport.asInt(body.get("orderIndex"));
        return value == null ? 0 : value;
    }

    private int count(ScriptContext ctx, String key, long id) {
        Map<String, Object> row = ctx.db.one(ctx.sql(key), Arrays.asList(id));
        return row == null || row.get("c") == null ? 0 : ((Number) row.get("c")).intValue();
    }

    /** 同父节点下同名节点数（S-173）：parent_id 空走 AtRoot 语句（唯一索引不约束 NULL）。 */
    private long countName(ScriptContext ctx, Long parentId, String name, long excludeId) {
        List<Object> params = new ArrayList<>();
        params.add(ctx.requireProjectId());
        params.add(ctx.requireWorkType());
        if (parentId != null) {
            params.add(parentId);
        }
        params.add(name);
        params.add(excludeId);
        String key = parentId == null
                ? "spec-performance.monitorTopology.countNameAtRoot"
                : "spec-performance.monitorTopology.countNameUnderParent";
        Map<String, Object> row = ctx.db.one(ctx.sql(key), params);
        return row == null || row.get("c") == null ? 0L : ((Number) row.get("c")).longValue();
    }

    private boolean exists(ScriptContext ctx, long id) {
        return ctx.db.one(ctx.sql("spec-performance.monitorTopology.get"),
                Arrays.asList(id, ctx.requireProjectId(), ctx.requireWorkType())) != null;
    }

    private String name(ScriptContext ctx) {
        Object raw = ctx.request.body().get("name");
        if (raw == null) {
            return null;
        }
        String name = raw.toString().trim();
        return name.isEmpty() ? null : name;
    }
}
