package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

/**
 * 部门列表（`GET /api/v1/departments`，需 `system:department:manage`）：按排序返回全部部门，
 * 并带上**该部门的人数**（用户表的 `department` 存的是部门名）。
 */
public class DepartmentList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return ctx.ok(ctx.db.list(ctx.sql("rbac.departmentList.list")));
    }
}
