package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 角色列表（`GET /api/v1/roles`，需 `system:role:manage`）。
 *
 * <p>返回 `[{id,code,name,description,builtin,permissionCodes,userCount}]`；
 * 权限点与用户数各用一次批量查询后按 role_code 归并，避免逐角色查库。</p>
 */
public class RoleList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Map<String, Object>> roles = ctx.db.list(ctx.sql("rbac.roleList.list"));

        Map<String, List<String>> permissions = new LinkedHashMap<>();
        for (Map<String, Object> row : ctx.db.list(ctx.sql("rbac.roleList.permissions"))) {
            permissions.computeIfAbsent((String) row.get("roleCode"), ignored -> new ArrayList<>())
                    .add((String) row.get("permissionCode"));
        }

        Map<String, Integer> userCounts = new LinkedHashMap<>();
        for (Map<String, Object> row : ctx.db.list(ctx.sql("rbac.roleList.userCounts"))) {
            userCounts.put((String) row.get("roleCode"), ((Number) row.get("cnt")).intValue());
        }

        for (Map<String, Object> row : roles) {
            String code = (String) row.get("code");
            row.put("builtin", RbacSupport.truthy(row.get("builtin")));
            row.put("permissionCodes", permissions.getOrDefault(code, List.of()));
            row.put("userCount", userCounts.getOrDefault(code, 0));
        }
        return ctx.ok(roles);
    }
}
