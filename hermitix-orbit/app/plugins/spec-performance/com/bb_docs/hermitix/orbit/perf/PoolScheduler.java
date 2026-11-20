package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资源池**分配策略**的裁决（V2-7）：PULL 模型下节点轮询来领，平台在**发活之前**按池策略判断
 * 「这一单此刻该不该给本机」——不通过就拒（作业留在 PENDING，等该轮到的节点来领）。这正是文档里
 * 「让节点上报后由平台裁决」的落法（不改成平台主动指派，保留 PULL 的简单性）。
 *
 * <p>策略（见 {@link PoolHandler}）：</p>
 * <ul>
 *   <li><b>LEAST_BUSY</b>：只给当前**在线资格成员里 running 任务数最少**的（并列都放行）；</li>
 *   <li><b>ROUND_ROBIN</b>：按资格成员的 `node_id` 升序轮询——游标 {@code perf_pool_cursor} 记「上次给了谁」，
 *       本轮只放行**它的下一个**；游标由 {@link #advanceCursor} 在**真正派出去之后**推进；</li>
 *   <li><b>EXCLUSIVE</b>：同一时刻只让**一台**占——只要有**别的**资格成员在跑，就拒。</li>
 * </ul>
 *
 * <p><b>资格成员</b>：在线的池成员；「有控制机」模式（MASTER_SLAVE）下只有**控制机**（策略在其上退化为放行）。
 * 无池 / 池已删 → **一律放行**（兼容老数据）。{@link #denyReason} 是**纯查询**（不写游标）——领取时会对
 * 若干候选各探一次，放在真正派活后再推进游标。</p>
 *
 * <p><b>边界</b>：被指派的节点若长期离线，该池的作业会等（策略的应有之义——不替它改决定）；非成员在
 * 候选查询里就被挡了，所以这里只对成员生效。</p>
 */
final class PoolScheduler {

    private PoolScheduler() {
    }

    /** 该节点此刻能否领走「属于 `scenarioId` 场景的」作业；不能则返回**拒绝原因**，能则返回 {@code null}。 */
    static String denyReason(ScriptContext ctx, Object scenarioId, long nodeId) {
        Map<String, Object> pool = poolOf(ctx, scenarioId);
        if (pool == null) {
            return null;   // 没配池：任何节点都能领
        }
        String strategy = PerfSupport.text(pool.get("strategy"), "LEAST_BUSY");
        List<Map<String, Object>> eligible = eligibleMembers(ctx, poolIdOf(pool), PerfSupport.text(pool.get("mode"), "DIRECT"));
        if (!contains(eligible, nodeId)) {
            return "不在本池的资格成员内";   // 兜底：候选查询本应已挡掉非成员 / 非控制机
        }
        if (eligible.size() <= 1) {
            return null;   // 只有一个资格成员（单机池 / 主从的控制机）：无可分配
        }
        if ("EXCLUSIVE".equals(strategy)) {
            return exclusiveDeny(eligible, nodeId);
        }
        if ("ROUND_ROBIN".equals(strategy)) {
            return roundRobinDeny(ctx, poolIdOf(pool), eligible, nodeId);
        }
        return leastBusyDeny(eligible, nodeId);
    }

    /** 派活成功后调用：ROUND_ROBIN 池把轮询游标推进到本节点（其它策略不动）。 */
    static void advanceCursor(ScriptContext ctx, Object scenarioId, long nodeId) {
        Map<String, Object> pool = poolOf(ctx, scenarioId);
        if (pool == null || !"ROUND_ROBIN".equals(PerfSupport.text(pool.get("strategy"), ""))) {
            return;
        }
        long poolId = poolIdOf(pool);
        int updated = ctx.db.execute(
                ctx.sql("spec-performance.poolCursor.update"),
                List.of(nodeId, ctx.now(), poolId));
        if (updated == 0) {
            ctx.db.insert(ctx.sql("spec-performance.poolCursor.insert"),
                    List.of(poolId, nodeId, ctx.now()));
        }
    }

    private static Map<String, Object> poolOf(ScriptContext ctx, Object scenarioId) {
        return ctx.db.one(
                ctx.sql("spec-performance.poolRef.poolOf"),
                List.of(scenarioId));
    }

    private static long poolIdOf(Map<String, Object> pool) {
        return ((Number) pool.get("id")).longValue();
    }

    /** 在线的池成员（MASTER_SLAVE 只留 CONTROLLER），按 `node_id` 升序——轮询顺序即此序。 */
    private static List<Map<String, Object>> eligibleMembers(ScriptContext ctx, long poolId, String mode) {
        List<Map<String, Object>> members = ctx.db.list(
                ctx.sql("spec-performance.poolNode.eligible"),
                List.of(poolId));
        List<Map<String, Object>> eligible = new ArrayList<>();
        for (Map<String, Object> member : members) {
            // S-309 R2：Machine.status JSON 在 Java 侧解（H2/MySQL 双兼容）
            Map<String, Object> st = parseStatus(member.get("statusJson"));
            if (!"ONLINE".equals(st.get("phase"))) {
                continue;
            }
            member.put("running", st.get("runningTasks") instanceof Number n ? n.intValue() : 0);
            if ("MASTER_SLAVE".equals(mode) && !"CONTROLLER".equals(member.get("role"))) {
                continue;
            }
            eligible.add(member);
        }
        return eligible;
    }

    private static String leastBusyDeny(List<Map<String, Object>> eligible, long nodeId) {
        int min = Integer.MAX_VALUE;
        for (Map<String, Object> member : eligible) {
            min = Math.min(min, running(member));
        }
        return runningOf(eligible, nodeId) == min ? null : "池策略 LEAST_BUSY：本机不是最闲的执行机";
    }

    private static String exclusiveDeny(List<Map<String, Object>> eligible, long nodeId) {
        for (Map<String, Object> member : eligible) {
            if (nodeIdOf(member) != nodeId && running(member) > 0) {
                return "池策略 EXCLUSIVE：已有别的执行机在跑";
            }
        }
        return null;
    }

    private static String roundRobinDeny(ScriptContext ctx, long poolId, List<Map<String, Object>> eligible, long nodeId) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.poolCursor.get"), List.of(poolId));
        long cursor = row == null || row.get("lastNodeId") == null ? -1 : ((Number) row.get("lastNodeId")).longValue();
        long chosen = nextInRotation(eligible, cursor);
        return chosen == nodeId ? null : "池策略 ROUND_ROBIN：本轮未轮到本机（轮到 #" + chosen + "）";
    }

    /** 轮询：游标为空 / 不在资格集 → 取第一个；否则取游标的下一个（循环）。eligible 已按 node_id 升序。 */
    private static long nextInRotation(List<Map<String, Object>> eligible, long cursor) {
        int index = -1;
        for (int i = 0; i < eligible.size(); i++) {
            if (nodeIdOf(eligible.get(i)) == cursor) {
                index = i;
                break;
            }
        }
        return nodeIdOf(eligible.get((index + 1) % eligible.size()));
    }

    private static boolean contains(List<Map<String, Object>> eligible, long nodeId) {
        for (Map<String, Object> member : eligible) {
            if (nodeIdOf(member) == nodeId) {
                return true;
            }
        }
        return false;
    }

    private static long nodeIdOf(Map<String, Object> member) {
        return ((Number) member.get("nodeId")).longValue();
    }

    private static int runningOf(List<Map<String, Object>> eligible, long nodeId) {
        for (Map<String, Object> member : eligible) {
            if (nodeIdOf(member) == nodeId) {
                return running(member);
            }
        }
        return 0;
    }

    private static int running(Map<String, Object> member) {
        Object value = member.get("running");
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    /** Machine.status JSON 解析（S-309 R2）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseStatus(Object json) {
        if (json instanceof Map<?, ?> m) {
            return new LinkedHashMap<>((Map<String, Object>) m);
        }
        try {
            return new tools.jackson.databind.ObjectMapper().readValue(String.valueOf(json), Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }
}
