package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.data.CacheStore;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 删除角色（`DELETE /api/v1/roles/{id}`，需 `system:role:manage`）：内置角色不可删。
 *
 * <p>同时清掉该角色的权限点与用户归属，避免留下悬空引用。</p>
 */
public class RoleDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql("rbac.role.selectById"), Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "角色不存在");
        }
        if (RbacSupport.truthy(row.get("builtin"))) {
            return ctx.error(1006, "内置角色不可删除");
        }

        String code = (String) row.get("code");
        ctx.db.execute(ctx.sql("rbac.rolePermission.deleteByRoleCode"), Arrays.asList(code));
        ctx.db.execute(ctx.sql("rbac.roleDelete.deleteUserRole"), Arrays.asList(code));
        ctx.db.execute(ctx.sql("rbac.roleDelete.delete"), Arrays.asList(id));
        // 角色权限点被清掉了：失效内核的授权缓存
        if (ctx.cache != null) {
            ctx.cache.evict(CacheStore.ROLE_PERMISSIONS_KEY);
        }
        return ctx.ok(Map.of("deleted", true));
    }
}
