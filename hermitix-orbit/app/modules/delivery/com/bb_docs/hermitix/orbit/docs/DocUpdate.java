package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 更新文档（`PUT …/docs/{id}`，需 `doc:manage`；`PUT /api/v1/me/docs/{id}` 改个人文档）。
 *
 * <p>入参：title、content，以及可选的 kind（改文档类型）、**parentId**（移动树节点，传 null = 移到顶层）。
 * 只改**本作用域**的文档；「当前项目」是只读聚合，不允许改。</p>
 */
public class DocUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        if (DocSupport.scopeOf(ctx) == DocSupport.Scope.PROJECT) {
            return ctx.error(1003, "「当前项目」是只读聚合视图，不能修改");
        }
        long id = ctx.pathId();
        if (!DocSupport.belongsToScope(ctx, id)) {
            return ctx.error(1004, "文档不存在");
        }
        Map<String, Object> body = ctx.request.body();
        String title = body.get("title") == null ? null : body.get("title").toString().trim();
        if (title == null || title.isEmpty()) {
            return ctx.error(1001, "文档标题不能为空");
        }
        ctx.db.execute(ctx.sql("docs.document.update"),
                Arrays.asList(title, body.get("content"), ctx.now(), id));

        // 文档类型：有传才改，其余保持
        if (body.containsKey("kind")) {
            ctx.db.execute(ctx.sql("docs.meta.updateKind"),
                    Arrays.asList(DocSupport.kind(body.get("kind")), id));
        }
        // 树节点：有传才动（null = 移到顶层）；不能挂到自己或自己的后代下
        if (body.containsKey("parentId")) {
            Long parentId = DocSupport.parentId(ctx, body.get("parentId"));
            if (parentId != null && DocSupport.isSelfOrDescendant(ctx, id, parentId)) {
                return ctx.error(1001, "不能移动到该文档（或其子文档）下");
            }
            DocSupport.linkNode(ctx, id, parentId);
        }
        return ctx.ok(Map.of("id", id));
    }
}
