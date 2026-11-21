package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 新建用户（`POST /api/v1/users`，需 `system:user:manage`）：写内核表 sys_user + sys_user_role。
 *
 * <p>口令必须 bcrypt 后入库——处理器不 import 宿主类，哈希统一走 `ctx.hashPassword(raw)`。</p>
 */
public class UserCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String username = body.get("username") == null ? null : body.get("username").toString().trim();
        String password = body.get("password") == null ? null : body.get("password").toString();
        if (username == null || username.isEmpty()) {
            return ctx.error(1001, "用户名不能为空");
        }
        if (password == null || password.length() < 6 || password.length() > 64) {
            return ctx.error(1001, "密码长度需在 6~64 个字符之间");
        }
        if (ctx.db.one(ctx.sql("rbac.userCreate.exists"), Arrays.asList(username)) != null) {
            return ctx.error(1005, "用户名已存在");
        }

        String hash = ctx.hashPassword(password);
        String now = ctx.now();
        Object roles = body.get("roles");
        // 用户与角色归属要么都写、要么都不写（否则会留下没有角色的半截用户）
        long id = ctx.db.tx(() -> {
            long userId = ctx.db.insert(
                    ctx.sql("rbac.userCreate.insert"),
                    Arrays.asList(username, hash, body.get("nickname"), body.get("email"),
                            body.get("phone"), body.get("department"), now, now));
            RbacSupport.assignRoles(ctx, userId, roles);
            return userId;
        });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("username", username);
        return ctx.ok(result);
    }
}
