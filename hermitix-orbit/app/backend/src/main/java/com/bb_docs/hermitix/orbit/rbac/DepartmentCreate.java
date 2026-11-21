package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** 新建部门（`POST /api/v1/departments`，需 `system:department:manage`）：入参 {name, description, sortOrder}。 */
public class DepartmentCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "部门名称不能为空");
        }
        if (name.length() > 64) {
            return ctx.error(1001, "部门名称过长（≤64）");
        }
        if (ctx.db.one(ctx.sql("rbac.department.existsByName"), Arrays.asList(name)) != null) {
            return ctx.error(1005, "部门名称已存在");
        }
        int sort = body.get("sortOrder") instanceof Number ? ((Number) body.get("sortOrder")).intValue() : 0;
        String now = ctx.now();
        long id = ctx.db.insert(
                ctx.sql("rbac.departmentCreate.insert"),
                Arrays.asList(name, body.get("description"), sort, now, now));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("name", name);
        return ctx.ok(result);
    }
}
