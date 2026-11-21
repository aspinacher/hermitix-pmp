package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

/**
 * 文档树（`GET …/docs/tree`，需 `doc:view`；`…/project-docs/tree` 走 `doc:view:project`）。
 *
 * <p>返回**扁平**列表（前端拼树）：每行是 `id / parentId / title / kind / orderIndex / workType`。
 * **三个作用域共用这一个处理器**（作用域由路径判定，见 {@link DocSupport#scopeOf}）：
 * 个人 / 当前工作类型 / 当前项目——最后一个是**只读聚合**，故多带一个 `workType` 标明每篇属于哪个类型。</p>
 */
public class DocTree implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        DocSupport.Scope scope = DocSupport.scopeOf(ctx);
        DocSupport.Filter filter = DocSupport.filter(ctx);
        // 个人文档没有 doc_scope 行（也就没有 s 别名），故个人作用域补一个 null 占位，列名保持一致
        String workTypeColumn = scope == DocSupport.Scope.PERSONAL
                ? ctx.sql("docs.tree.workTypeNull") : ctx.sql("docs.tree.workTypeScoped");
        return ctx.ok(ctx.db.list(
                ctx.sql("docs.tree.select") + " " + workTypeColumn + " "
                        + filter.from() + " " + filter.where()
                        + ctx.sql("docs.tree.order"),
                filter.params()));
    }
}
