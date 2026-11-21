package com.bb_docs.hermitix.orbit.knowledge;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 知识库条目**点赞 / 取消点赞**（`POST .../knowledge/{id}/like`，`knowledge:view`）——按当前用户切换。
 *
 * <p>一个用户对一条最多一赞（`knowledge_like` 唯一键）；主表 `likes` 计数随之加减（不会减到负）。</p>
 */
public class KnowledgeLike implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        if (ctx.db.one(ctx.sql("knowledge.knowledgeLike.exists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "条目不存在");
        }
        String me = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
        if (me == null) {
            return ctx.error(1003, "请先登录");
        }
        boolean liked = ctx.db.one(
                ctx.sql("knowledge.like.exists"),
                Arrays.asList(id, me)) != null;
        if (liked) {
            ctx.db.execute(ctx.sql("knowledge.knowledgeLike.delete"), Arrays.asList(id, me));
            ctx.db.execute(ctx.sql("knowledge.knowledgeLike.dec"), Arrays.asList(id));
        } else {
            ctx.db.insert(ctx.sql("knowledge.knowledgeLike.insert"),
                    Arrays.asList(id, me, ctx.now()));
            ctx.db.execute(ctx.sql("knowledge.knowledgeLike.inc"), Arrays.asList(id));
        }
        Map<String, Object> row = ctx.db.one(ctx.sql("knowledge.knowledgeLike.likes"), Arrays.asList(id));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("liked", !liked);
        result.put("likes", row == null ? 0 : row.get("likes"));
        return ctx.ok(result);
    }
}
