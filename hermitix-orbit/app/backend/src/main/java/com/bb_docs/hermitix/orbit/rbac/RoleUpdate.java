package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 编辑角色（`PUT /api/v1/roles/{id}`，需 `system:role:manage`）：编码不可改，内置角色不可改。 */
public class RoleUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql("rbac.role.selectById"), Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "角色不存在");
        }
        if (RbacSupport.truthy(row.get("builtin"))) {
            return ctx.error(1006, "内置角色不可修改");
        }

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "角色名称不能为空");
        }
        ctx.db.execute(ctx.sql("rbac.roleUpdate.update"),
                Arrays.asList(name, body.get("description"), id));
        return ctx.ok(Map.of("id", id));
    }
}
