package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 用户详情（`GET /api/v1/users/{id}`，需 `system:user:manage`）。 */
public class UserDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(
                ctx.sql("rbac.userDetail.select"),
                Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "用户不存在");
        }

        List<Map<String, Object>> links = ctx.db.list(
                ctx.sql("rbac.userDetail.roles"),
                Arrays.asList(id));
        row.put("enabled", RbacSupport.truthy(row.get("enabled")));
        List<Object> roleCodes = new ArrayList<>();
        List<Object> roleNames = new ArrayList<>();
        for (Map<String, Object> link : links) {
            roleCodes.add(link.get("roleCode"));
            roleNames.add(link.get("roleName") == null ? link.get("roleCode") : link.get("roleName"));
        }
        row.put("roles", roleCodes);
        row.put("roleNames", roleNames);
        return ctx.ok(row);
    }
}
