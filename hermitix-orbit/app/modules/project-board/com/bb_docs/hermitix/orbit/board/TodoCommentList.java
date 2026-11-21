package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 卡片评论列表 / 发表（`GET` / `POST .../todos/{id}/comments`，`board:view` / `todo:comment`）。
 *
 * <p>评论是**卡片级**的协作（H-15）。`POST` 时从正文里抽 `@用户名` 存进 `mentions`（前端据此高亮），
 * 并广播 `board.mention` 事件（谁关心谁接，如通知插件推提醒）；同时记一条 `COMMENTED` 活动。</p>
 */
public class TodoCommentList implements ApiHandler {

    /**
     * 从正文里抽 @提及，定界＝**`@` 前一字符不是词字符**（字母 / 数字 / 下划线 / 点 / 连字符；无前字符＝行首）。
     *
     * <p>为什么不是「行首或空格后」（22 册 §2.2 的旧措辞）：那条规则的**理由**是「避免邮件地址误伤」，而字面按
     * 空格定界会**误伤中文标点后的提及**——`@a，@b` 里 `@b` 是正常提及却抽不出，比不实现更坏。按词字符定界是同一
     * 理由的准确落法：邮箱里 `@` 前必是词字符（`a@b.com`）→ 不匹配；行首 / 空格 / 标点 / 括号 前的 `@` 都是真提及。</p>
     *
     * <p>字符集要覆盖**合法的用户名**——用户名本身几乎不限字符（只校非空与唯一），故至少要认连字符与点，
     * 否则 `@it-user` 会被截成 `it`，被 @ 的人永远收不到。更深的一层（按昵称命中、歧义报错、字符集对齐）见待办 S-207。</p>
     */
    private static final Pattern MENTION =
            Pattern.compile("(?m)(?:^|[^\\w.\\-])@([A-Za-z0-9_\\-.\\u4e00-\\u9fa5]+)");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long todoId = ctx.pathId();

        Map<String, Object> todo = ctx.db.one(
                ctx.sql("project-board.todo.idTitle"),
                Arrays.asList(todoId, projectId, workType));
        if (todo == null) {
            return ctx.error(1004, "卡片不存在");
        }

        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String content = body.get("content") == null ? "" : body.get("content").toString().trim();
            if (content.isEmpty()) {
                return ctx.error(1001, "评论内容不能为空");
            }
            List<String> mentions = extractMentions(content);
            String author = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
            long id = ctx.db.insert(
                    ctx.sql("project-board.todoComment.insert"),
                    Arrays.asList(projectId, workType, todoId, content,
                            mentions.isEmpty() ? null : String.join(",", mentions), author, ctx.now()));
            BoardSupport.recordActivity(ctx, todoId, "COMMENTED", "发表了评论");
            BoardSupport.publishTodo(ctx, "todo.commented", todoId, todo.get("title"), null);
            // @提及 → 广播（带卡片 key / 标题与提及名单，订阅方不必回查；作用域必须带够，见 S-88 §2.3）
            if (!mentions.isEmpty()) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("todoId", todoId);
                payload.put("key", BoardSupport.key((String) ctx.project.get("slug"), todoId));
                payload.put("title", todo.get("title"));
                payload.put("from", author);
                payload.put("mentions", mentions);
                payload.put("projectId", projectId);
                payload.put("workType", workType);
                ctx.publish("board.mention", payload);
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            result.put("mentions", mentions);
            return ctx.ok(result);
        }

        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("project-board.todoComment.list"),
                Arrays.asList(todoId));
        return ctx.ok(rows);
    }

    /** 抽取正文里的 @用户名（去重、保序）。 */
    static List<String> extractMentions(String content) {
        List<String> mentions = new ArrayList<>();
        Matcher matcher = MENTION.matcher(content);
        while (matcher.find()) {
            String name = matcher.group(1);
            if (!mentions.contains(name)) {
                mentions.add(name);
            }
        }
        return mentions;
    }
}
