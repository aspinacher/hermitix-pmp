package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 删除部门（`DELETE /api/v1/departments/{id}`，需 `system:department:manage`）。
 *
 * <p>部门下**还有用户**时不允许删除（1005）——用户上的部门名会变成悬空值。先把这些用户改到别的部门，
 * 或改掉部门名。</p>
 */
public class DepartmentDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql("rbac.department.nameById"), Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "部门不存在");
        }
        String name = (String) row.get("name");
        long users = ctx.db.count(ctx.sql("rbac.departmentDelete.count"), Arrays.asList(name));
        if (users > 0) {
            return ctx.error(1005, "该部门下还有 " + users + " 个用户，请先把他们调整到其它部门");
        }
        ctx.db.execute(ctx.sql("rbac.departmentDelete.delete"), Arrays.asList(id));
        return ctx.ok(Map.of("deleted", true));
    }
}
