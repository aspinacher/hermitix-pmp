package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 重置用户密码（`POST /api/v1/users/{id}/reset-password`，需 `system:user:manage`）。
 *
 * <p>入参 `{password}`；bcrypt 后写库，并把 token_epoch 推到当前毫秒——该用户此前签发的令牌
 * 签发时间更早，因而立即失效（与内核 Authenticator 改密同一套机制）。</p>
 */
public class ResetPassword implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("rbac.user.existsById"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "用户不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String password = body.get("password") == null ? null : body.get("password").toString();
        if (password == null || password.length() < 6 || password.length() > 64) {
            return ctx.error(1001, "密码长度需在 6~64 个字符之间");
        }

        ctx.db.execute(ctx.sql("rbac.resetPassword.update"),
                Arrays.asList(ctx.hashPassword(password), System.currentTimeMillis(), ctx.now(), id));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("reset", true);
        return ctx.ok(result);
    }
}
