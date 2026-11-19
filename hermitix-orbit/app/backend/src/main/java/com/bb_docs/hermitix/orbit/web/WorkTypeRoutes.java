package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.List;
import java.util.Map;

/**
 * **工作类型读取口**（S-86 P0）：GET /api/v1/work-types —— 登录即可读，返回启用中的类型
 * （sys_work_type 真源；表不可用时回落内置八项，**离线可用**）。前端切换器与类型节点据此渲染。
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class WorkTypeRoutes {

    private final DataAccess data;

    WorkTypeRoutes(Database database) {
        this.data = new DataAccess(database);
    }

    void register(Router router) {
        router.add("GET", "/api/v1/work-types", this::list);
    }

    private Object list(ScriptContext ctx) {
        List<Map<String, Object>> rows = WorkTypes.list(data);
        return ctx.ok(rows != null ? rows : WorkTypes.fallback());
    }
}
