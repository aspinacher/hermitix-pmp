package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.List;

/**
 * 文档列表（`GET …/docs`，需 `doc:view`）：按**当前作用域**分页，用于搜索 / 兼容列表视图。
 *
 * <p>过滤：`keyword`（标题 / 正文）、`kind`（文档类型）。作用域由路径判定（见 {@link DocSupport#scopeOf}）：
 * 个人只看本人的、工作类型只看本工作空间、当前项目聚合各工作类型（只读）。
 * **「分类」字段已移除**（改用文档树 + 后续的标签）。</p>
 */
public class DocList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        DocSupport.Filter filter = DocSupport.filter(ctx);
        List<Object> params = filter.newParams();
        String where = filter.where();
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("docs.list.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        String kind = ctx.request.param("kind");
        if (kind != null && !kind.isEmpty()) {
            where += ctx.sql("docs.list.whereKind");
            params.add(kind);
        }
        return ctx.ok(ctx.db.page(
                ctx.sql("docs.list.list") + " " + filter.from() + " " + where
                        + ctx.sql("docs.list.order"),
                ctx.sql("docs.list.count") + " " + filter.from() + " " + where,
                params, ctx.getPageNum(), ctx.getPageSize()));
    }
}
