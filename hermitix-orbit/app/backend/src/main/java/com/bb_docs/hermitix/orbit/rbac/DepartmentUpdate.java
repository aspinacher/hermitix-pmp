package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 修改部门（`PUT /api/v1/departments/{id}`，需 `system:department:manage`）：
 * 入参 {name, description, sortOrder}。**改名会级联**把用户上存的旧部门名一并改掉——
 * `sys_user.department` 存的是**部门名**（不是 id），不级联会留下对不上的旧值。
 */
public class DepartmentUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql("rbac.department.nameById"), Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "部门不存在");
        }
        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "部门名称不能为空");
        }
        String oldName = (String) row.get("name");
        if (!name.equals(oldName)
                && ctx.db.one(ctx.sql("rbac.department.existsByName"), Arrays.asList(name)) != null) {
            return ctx.error(1005, "部门名称已存在");
        }
        int sort = body.get("sortOrder") instanceof Number ? ((Number) body.get("sortOrder")).intValue() : 0;
        ctx.db.execute(ctx.sql("rbac.departmentUpdate.update"),
                Arrays.asList(name, body.get("description"), sort, ctx.now(), id));
        if (!name.equals(oldName)) {
            ctx.db.execute(ctx.sql("rbac.departmentUpdate.updateUsers"),
                    Arrays.asList(name, oldName));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("name", name);
        return ctx.ok(result);
    }
}
