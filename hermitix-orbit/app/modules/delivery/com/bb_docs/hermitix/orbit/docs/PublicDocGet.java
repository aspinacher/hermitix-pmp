package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 匿名读取分享的文档（`GET /api/v1/public/docs/{token}`，**无需登录**）。
 *
 * <p>分享链接 `/share/docs/{token}` 背后的只读接口：按 token 取一篇文档的标题 + 类型 + 正文，
 * 不给任何工作空间 / 权限上下文（清单里标了 `anonymous`）。取消分享（删 token）后即取不到。</p>
 */
public class PublicDocGet implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String token = ctx.request.pathVar("token");
        Map<String, Object> row = ctx.db.one(
                ctx.sql("docs.public.select"),
                Arrays.asList(token));
        return row == null ? ctx.error(1004, "分享不存在或已取消") : ctx.ok(row);
    }
}
