package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 删除用户（`DELETE /api/v1/users/{id}`，需 `system:user:manage`）：一并清掉其角色归属。 */
public class UserDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("rbac.user.existsById"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "用户不存在");
        }
        // 护栏：系统至少保留一个管理员，防止把最后一个管理员删掉导致无人能管平台
        if (isLastAdmin(ctx, id)) {
            return ctx.error(1006, "系统至少需要保留一个管理员，无法删除该用户");
        }
        ctx.db.execute(ctx.sql("rbac.userRole.deleteByUserId"), Arrays.asList(id));
        ctx.db.execute(ctx.sql("rbac.userDelete.delete"), Arrays.asList(id));
        return ctx.ok(Map.of("deleted", true));
    }

    /** 该用户是否为当前唯一的管理员。 */
    private static boolean isLastAdmin(ScriptContext ctx, long userId) {
        if (ctx.db.count(ctx.sql("rbac.userRole.countAdminForUser"),
                Arrays.asList(userId)) == 0) {
            return false;
        }
        return ctx.db.count(ctx.sql("rbac.userRole.countAdminTotal")) <= 1;
    }
}
