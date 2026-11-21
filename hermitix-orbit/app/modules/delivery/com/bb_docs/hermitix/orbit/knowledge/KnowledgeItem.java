package com.bb_docs.hermitix.orbit.knowledge;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 知识库条目详情 / 编辑 / 删除（`GET` / `PUT` / `DELETE .../knowledge/{id}`）。
 *
 * <p>`GET` 读详情并**浏览数 +1**（返回是否已点赞）；`PUT` 全量更新；`DELETE` 软删。</p>
 */
public class KnowledgeItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> entry = ctx.db.one(
                ctx.sql("knowledge.knowledgeItem.select"),
                Arrays.asList(id, projectId, workType));
        if (entry == null) {
            return ctx.error(1004, "条目不存在");
        }
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("DELETE".equals(method)) {
            ctx.db.execute(ctx.sql("knowledge.knowledgeItem.delete"),
                    Arrays.asList(ctx.now(), id));
            return ctx.ok(Map.of("deleted", 1));
        }
        if ("PUT".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String title = KnowledgeList.text(body.get("title"));
            if (title == null) {
                return ctx.error(1001, "请给出标题");
            }
            ctx.db.execute(ctx.sql("knowledge.knowledgeItem.update"),
                    Arrays.asList(KnowledgeList.kindOf(body.get("kind")), title,
                            KnowledgeList.text(body.get("content")), KnowledgeList.text(body.get("tags")),
                            Boolean.parseBoolean(String.valueOf(body.getOrDefault("pinned", false))) ? 1 : 0,
                            ctx.now(), id));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        // GET：浏览数 +1（并把自增后的值回给前端）
        ctx.db.execute(ctx.sql("knowledge.knowledgeItem.viewInc"), Arrays.asList(id));
        Object views = entry.get("views");
        entry.put("views", views instanceof Number ? ((Number) views).intValue() + 1 : 1);
        String me = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
        entry.put("liked", ctx.db.one(
                ctx.sql("knowledge.like.exists"),
                Arrays.asList(id, me)) != null);
        return ctx.ok(entry);
    }
}
