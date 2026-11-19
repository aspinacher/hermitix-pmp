package com.bb_docs.hermitix.orbit.executor;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理员**预建节点**（`POST /api/v1/nodes`，需 `executor:manage`）。
 *
 * <p>执行机注册是「按名认领」——平台必须先有这个节点它才能上线（见 {@link NodeRegister}）。
 * 本接口就是那个「先有」的入口：管理员报节点名与并发上限，初始状态 OFFLINE，等执行机来认领。</p>
 *
 * <p>重名视为已存在：直接返回既有节点（幂等）——运维重放建节点的请求不会报错半截。</p>
 */
public class NodeCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? "" : body.get("name").toString().trim();
        if (name.isEmpty()) {
            return ctx.error(1001, "缺少节点名（name）");
        }
        Object concurrencyRaw = body.get("concurrency");
        Integer concurrency = null;
        if (concurrencyRaw instanceof Number number && number.intValue() > 0) {
            concurrency = number.intValue();
        }

        Map<String, Object> existing = ctx.db.one(
                ctx.sql("executor.node.byName"), List.of(name));
        if (existing != null) {
            return ctx.ok(existing);
        }

        String now = ctx.now();
        long id = ctx.db.insert(
                ctx.sql("executor.nodeCreate.insert"),
                Arrays.asList(name, concurrency));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("name", name);
        result.put("status", "OFFLINE");
        result.put("concurrency", concurrency);
        return ctx.ok(result);
    }
}
