package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;

/**
 * 指派给我的缺陷（`GET /api/v1/me/defects`，需 `defect:view`）——**跨工作空间**。
 *
 * <p>只回未关闭的缺陷；可见性判定与内核一致：项目公开，或我是成员（ADMIN 全量）。</p>
 */
public class MyDefects implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        if (ctx.user == null) {
            return ctx.error(1002, "未认证");
        }
        long userId = ((Number) ctx.user.get("userId")).longValue();
        Object roles = ctx.user.get("roles");
        boolean admin = roles instanceof List && ((List<?>) roles).contains("ADMIN");

        List<Object> params = new ArrayList<>();
        params.add(ctx.user.get("username"));
        String access = ctx.sql("defect.myDefects.access");
        if (admin) {
            access = "";
        } else {
            params.add(userId);
        }

        return ctx.ok(ctx.db.list(
                ctx.sql("defect.myDefects.list") + access + ctx.sql("defect.myDefects.listOrder"),
                params));
    }
}
