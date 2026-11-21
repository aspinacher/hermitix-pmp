package com.bb_docs.hermitix.orbit.knowledge;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 知识库条目列表 / 新建（`GET` / `POST .../knowledge`，`knowledge:view` / `knowledge:manage`）。
 *
 * <p>项目级（`project_id` + `work_type`）。`GET` 支持按 `kind` / `tag` / `keyword` 过滤，
 * `sort=recent`（默认，最近更新）或 `sort=hot`（点赞 / 浏览高）；**置顶恒在最前**。
 * `POST` 入参 `{kind, title, content, tags}`，`title` 必填。</p>
 */
public class KnowledgeList implements ApiHandler {

    /** 条目类型的**内置默认**（前端「知识库类型」字典 `knowledge.kinds.options` 的内置项；类型本身可自定义）。 */
    static final String DEFAULT_KIND = "EXPERIENCE";

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String title = text(body.get("title"));
            if (title == null) {
                return ctx.error(1001, "请给出标题");
            }
            String now = ctx.now();
            long id = ctx.db.insert(
                    ctx.sql("knowledge.list.insert"),
                    Arrays.asList(projectId, workType, kindOf(body.get("kind")), title, text(body.get("content")),
                            text(body.get("tags")), ctx.user == null ? null : ctx.user.get("username"), now, now));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        List<Object> params = new ArrayList<>(Arrays.asList(projectId, workType));
        String where = ctx.sql("knowledge.list.where");
        String kind = text(ctx.request.param("kind"));
        if (kind != null) {
            where += ctx.sql("knowledge.list.whereKind");
            params.add(kindOf(kind));
        }
        String tag = text(ctx.request.param("tag"));
        if (tag != null) {
            where += ctx.sql("knowledge.list.whereTag");
            params.add("%" + tag + "%");
        }
        String keyword = text(ctx.request.param("keyword"));
        if (keyword != null) {
            where += ctx.sql("knowledge.list.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        String order = "hot".equalsIgnoreCase(text(ctx.request.param("sort")))
                ? ctx.sql("knowledge.list.orderHot")
                : ctx.sql("knowledge.list.orderRecent");
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("knowledge.list.list") + where + order,
                params);
        return ctx.ok(rows);
    }

    /** 归一化条目类型：**接受任意合法 code**（类型可在「知识库类型」字典里自定义）；空 / 非法回落 {@link #DEFAULT_KIND}。 */
    static String kindOf(Object value) {
        String kind = value == null ? null : value.toString().trim().toUpperCase(Locale.ROOT);
        if (kind == null || kind.isEmpty()) {
            return DEFAULT_KIND;
        }
        return kind.matches("[A-Z0-9_]{1,32}") ? kind : DEFAULT_KIND;
    }

    /** 取字符串（空串按缺失处理返回 null）。 */
    static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}
