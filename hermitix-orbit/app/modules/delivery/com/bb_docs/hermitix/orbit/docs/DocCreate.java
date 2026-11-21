package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 新建文档（`POST …/docs`，需 `doc:manage`；`POST /api/v1/me/docs` 建个人文档）。
 *
 * <p>入参：title、content、kind（类型，缺省 MARKDOWN）、parentId（**父文档**，可空=顶层）。
 * **没有「分类」字段**（已移除）。作用域由路径判定：个人（只有本人可见）/ 当前工作类型；
 * 「当前项目」是只读聚合，**不允许新建**（无对应路由，这里再兜一次）。</p>
 */
public class DocCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        DocSupport.Scope scope = DocSupport.scopeOf(ctx);
        if (scope == DocSupport.Scope.PROJECT) {
            return ctx.error(1003, "「当前项目」是只读聚合视图，请到「个人」或「当前工作类型」下新建文档");
        }
        Map<String, Object> body = ctx.request.body();
        String title = body.get("title") == null ? null : body.get("title").toString().trim();
        if (title == null || title.isEmpty()) {
            return ctx.error(1001, "文档标题不能为空");
        }
        String kind = DocSupport.kind(body.get("kind"));
        Long parentId = DocSupport.parentId(ctx, body.get("parentId"));
        long projectId = scope == DocSupport.Scope.PERSONAL ? DocSupport.NO_PROJECT : ctx.requireProjectId();
        String workType = scope == DocSupport.Scope.PERSONAL ? null : ctx.requireWorkType();
        String now = ctx.now();
        long id = ctx.db.insert(
                ctx.sql("docs.document.insert"),
                Arrays.asList(projectId, title, body.get("content"),
                        ctx.user == null ? null : ctx.user.get("username"), now, now));
        // 归属：个人 → doc_personal（只有本人可见）；工作类型 → doc_scope
        if (scope == DocSupport.Scope.PERSONAL) {
            ctx.db.insert(ctx.sql("docs.personal.insert"),
                    Arrays.asList(id, DocSupport.currentUserId(ctx)));
        } else {
            ctx.db.insert(ctx.sql("docs.scope.insert"),
                    Arrays.asList(id, workType));
        }
        ctx.db.insert(ctx.sql("docs.meta.insert"),
                Arrays.asList(id, kind));
        DocSupport.linkNode(ctx, id, parentId);
        return ctx.ok(Map.of("id", id));
    }
}
