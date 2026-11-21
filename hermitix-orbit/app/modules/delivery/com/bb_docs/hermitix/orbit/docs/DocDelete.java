package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 删除文档（`DELETE …/docs/{id}`，需 `doc:manage`；`DELETE /api/v1/me/docs/{id}` 删个人文档）；软删。
 *
 * <p>删之前先安置子文档：**上提一级**（挂到被删文档的父下），免得它们既不在顶层、父又没了而「消失」；
 * 同时删掉树节点行与它的分享链接（分享立刻失效）。只删**本作用域**的文档。</p>
 */
public class DocDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        if (DocSupport.scopeOf(ctx) == DocSupport.Scope.PROJECT) {
            return ctx.error(1003, "「当前项目」是只读聚合视图，不能删除");
        }
        long id = ctx.pathId();
        if (!DocSupport.belongsToScope(ctx, id)) {
            return ctx.error(1004, "文档不存在");
        }
        Map<String, Object> node = ctx.db.one(
                ctx.sql("docs.node.parentOfDoc"), Arrays.asList(id));
        Object parentId = node == null ? null : node.get("parentId");

        // 子文档上提一级
        ctx.db.execute(ctx.sql("docs.node.updateParent"),
                Arrays.asList(parentId, id));
        ctx.db.execute(ctx.sql("docs.node.deleteByDoc"), Arrays.asList(id));
        ctx.db.execute(ctx.sql("docs.share.deleteByDoc"), Arrays.asList(id));
        ctx.db.execute(ctx.sql("docs.document.softDelete"),
                Arrays.asList(ctx.now(), id));
        return ctx.ok(Map.of("deleted", true));
    }
}
