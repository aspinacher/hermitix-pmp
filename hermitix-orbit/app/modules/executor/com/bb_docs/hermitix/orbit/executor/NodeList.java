package com.bb_docs.hermitix.orbit.executor;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 执行节点列表（`GET /api/v1/nodes`，需 `executor:view`）：Machine 资源的字段拆装视图——
 * S-309 R2 起统一列出全部 Machine（运维中心与执行机共用一份机器台账，K8s「一切皆资源」口径），
 * 响应字段名与旧 executor_node 时代完全一致（前端零改动）。
 *
 * @author aspinacher
 * @since 2026-10-06
 */
public class NodeList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("executor.nodeList.list"));
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> spec = MachineSupport.parse(row.get("spec"));
            Map<String, Object> status = MachineSupport.parse(row.get("status"));
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("id", row.get("id"));
            node.put("name", row.get("name"));
            node.put("address", spec.get("address"));
            node.put("status", status.get("phase"));
            node.put("runningTasks", status.get("runningTasks"));
            node.put("concurrency", spec.get("concurrency"));
            node.put("cpuUsage", status.get("cpuUsage"));
            node.put("memoryUsage", status.get("memoryUsage"));
            // 迁移期两个键名并存（V2 用 lastHeartbeat、R2 起写 lastSeen）——读侧都认
            node.put("lastHeartbeat", status.get("lastSeen") != null ? status.get("lastSeen") : status.get("lastHeartbeat"));
            nodes.add(node);
        }
        return ctx.ok(nodes);
    }
}
