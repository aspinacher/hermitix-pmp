package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.data.CacheStore;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 全量替换角色权限（`POST /api/v1/roles/{id}/permissions`，需 `system:role:manage`）。
 *
 * <p>入参 `{permissionCodes:[...]}`；先清空该角色的权限点再逐条写入——**整体替换**，
 * 因此两步必须同一个事务。内置角色的权限随插件清单同步，不允许在此手工修改。</p>
 */
public class GrantPermissions implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql("rbac.role.selectById"), Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "角色不存在");
        }
        if (RbacSupport.truthy(row.get("builtin"))) {
            return ctx.error(1006, "内置角色的权限由插件清单同步，不可手工修改");
        }

        Map<String, Object> body = ctx.request.body();
        Object raw = body.get("permissionCodes");
        List<?> list = raw instanceof List ? (List<?>) raw : List.of();
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (Object code : list) {
            if (code != null && !code.toString().isEmpty()) {
                unique.add(code.toString());
            }
        }
        List<String> codes = new ArrayList<>(unique);

        String roleCode = (String) row.get("code");
        // 事务内不必关心连接：ctx.db 会复用同一条
        ctx.db.tx(() -> {
            ctx.db.execute(ctx.sql("rbac.rolePermission.deleteByRoleCode"), Arrays.asList(roleCode));
            for (String permission : codes) {
                ctx.db.insert(ctx.sql("rbac.grantPermissions.insert"),
                        Arrays.asList(roleCode, permission));
            }
            return null;
        });

        // 授权变了：失效内核的授权缓存（键是内核与 rbac 的字符串契约，见 CacheStore）
        if (ctx.cache != null) {
            ctx.cache.evict(CacheStore.ROLE_PERMISSIONS_KEY);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("roleCode", roleCode);
        result.put("permissionCodes", codes);
        return ctx.ok(result);
    }
}
