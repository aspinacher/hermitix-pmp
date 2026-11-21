package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 编辑用户（`PUT /api/v1/users/{id}`，需 `system:user:manage`）。
 *
 * <p>用户名不可改、入参不带密码（改密走 reset-password）；角色集合整体替换。</p>
 */
public class UserUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("rbac.user.existsById"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "用户不存在");
        }

        Map<String, Object> body = ctx.request.body();
        Object roles = body.get("roles");
        // 护栏：不能把最后一个管理员的 ADMIN 角色摘掉（否则无人能管平台）
        if (stripsLastAdmin(ctx, id, roles)) {
            return ctx.error(1006, "系统至少需要保留一个管理员，不能移除其管理员角色");
        }
        String now = ctx.now();
        // 资料与角色归属要么都改、要么都不改
        ctx.db.tx(() -> {
            ctx.db.execute(
                    ctx.sql("rbac.userUpdate.update"),
                    Arrays.asList(body.get("nickname"), body.get("email"), body.get("phone"),
                            body.get("department"), now, id));
            RbacSupport.assignRoles(ctx, id, roles);
            return null;
        });
        return ctx.ok(Map.of("id", id));
    }

    /** 新的角色集合是否会把「当前唯一的管理员」降级（即去掉其 ADMIN 角色）。 */
    private static boolean stripsLastAdmin(ScriptContext ctx, long userId, Object roles) {
        List<?> codes = roles instanceof List ? (List<?>) roles : List.of();
        for (Object code : codes) {
            if (code != null && "ADMIN".equals(code.toString())) {
                return false;
            }
        }
        if (ctx.db.count(ctx.sql("rbac.userRole.countAdminForUser"),
                Arrays.asList(userId)) == 0) {
            return false;
        }
        return ctx.db.count(ctx.sql("rbac.userRole.countAdminTotal")) <= 1;
    }
}
