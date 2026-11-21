package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** 新建角色（`POST /api/v1/roles`，需 `system:role:manage`）：入参 {code,name,description}。 */
public class RoleCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String code = body.get("code") == null ? null : body.get("code").toString().trim();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (code == null || code.isEmpty()) {
            return ctx.error(1001, "角色编码不能为空");
        }
        if (!code.matches("[A-Z][A-Z0-9_]*")) {
            return ctx.error(1001, "角色编码需大写字母开头，可含数字与下划线");
        }
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "角色名称不能为空");
        }
        if (ctx.db.one(ctx.sql("rbac.roleCreate.exists"), Arrays.asList(code)) != null) {
            return ctx.error(1005, "角色编码已存在");
        }

        long id = ctx.db.insert(
                ctx.sql("rbac.roleCreate.insert"),
                Arrays.asList(code, name, body.get("description")));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("code", code);
        return ctx.ok(result);
    }
}
