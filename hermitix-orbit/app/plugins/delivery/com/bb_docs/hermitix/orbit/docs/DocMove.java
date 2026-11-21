package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * **移动**文档树节点（`PUT …/docs/{id}/move`，需 `doc:manage`；个人文档走 `PUT /api/v1/me/docs/{id}/move`）。
 *
 * <p>入参 `{parentId}`（缺省 / null = 移到顶层）。前端「拖拽移夹」调的就是它——**与正文解耦**：
 * {@code DocUpdate} 也能改父节点，但它要求同时带 title/content，拖一下不该为此把正文整个填一遍。</p>
 *
 * <p>三类校验：作用域（「当前项目」只读）、存在性（本作用域内）、**环**（不能挂到自己或自己的后代下）、
 * 以及目标父文档也在本作用域内。</p>
 */
public class DocMove implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        if (DocSupport.scopeOf(ctx) == DocSupport.Scope.PROJECT) {
            return ctx.error(1003, "「当前项目」是只读聚合视图，不能修改");
        }
        long id = ctx.pathId();
        if (!DocSupport.belongsToScope(ctx, id)) {
            return ctx.error(1004, "文档不存在");
        }
        Long parentId = DocSupport.parentId(ctx, ctx.request.body().get("parentId"));
        if (parentId != null) {
            if (!DocSupport.belongsToScope(ctx, parentId)) {
                return ctx.error(1004, "目标文档不存在");
            }
            if (DocSupport.isSelfOrDescendant(ctx, id, parentId)) {
                return ctx.error(1001, "不能移动到该文档（或其子文档）下");
            }
        }
        DocSupport.linkNode(ctx, id, parentId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("parentId", parentId);
        return ctx.ok(result);
    }
}
