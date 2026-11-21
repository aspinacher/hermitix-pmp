package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Map;

/**
 * 文档详情（`GET …/docs/{id}`，需 `doc:view`；`…/me/docs/{id}` 个人、`…/project-docs/{id}` 只读聚合）。
 *
 * <p>含正文、文档类型（kind）与**父文档**（parentId，树用）。只能在**本作用域**里取——
 * 个人取不到别人的、工作类型取不到别的类型 / 项目的。</p>
 */
public class DocDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        DocSupport.Filter filter = DocSupport.filter(ctx);
        Map<String, Object> row = ctx.db.one(
                ctx.sql("docs.detail.select") + " "
                        + filter.from() + " " + filter.where() + ctx.sql("docs.andId"),
                DocSupport.append(filter.params(), id));
        return row == null ? ctx.error(1004, "文档不存在") : ctx.ok(row);
    }
}
