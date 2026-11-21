package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 看板的公共小工具：布尔/整数归一化、标签互转、卡片 key、便签墙画布归属。 */
final class BoardSupport {

    /** 「便签墙」默认画布名（老便签回填、以及工作空间还没有画布时都用它）。 */
    static final String DEFAULT_CANVAS = "默认便签墙";

    /**
     * 便签墙的**作用域**：`work_type` 为空串表示**项目级**（整个项目共享、跨工作类型）；
     * 否则是**工作类型级**（当前项目 × 工作类型）。
     */
    static final String PROJECT_SCOPE = "";

    /**
     * 本次请求是否走**项目级**路径——便签墙的作用域由此判定。
     *
     * <p>路径是唯一能让**路由层**卡不同权限的抓手（同一个请求带不同参数没法在路由上区分权限），
     * 所以项目级用独立路径 `/project-canvases*`、`/project-notes*`，对应的权限点也更宽（`board:view:project` /
     * `board:manage:project`）。</p>
     */
    static boolean projectScope(ScriptContext ctx) {
        String path = ctx.request.path == null ? "" : ctx.request.path;
        return path.contains("/project-canvases") || path.contains("/project-notes");
    }

    /** 本次请求的便签墙作用域 → 落到 `pm_canvas.work_type` 的值（项目级空串；工作类型级取当前类型）。 */
    static String scopeWorkType(ScriptContext ctx) {
        return projectScope(ctx) ? PROJECT_SCOPE : ctx.requireWorkType();
    }

    private BoardSupport() {
    }

    /** 0/1（SQLite 给整数、MySQL 可能给布尔）、布尔、字符串、null 统一成布尔。 */
    static boolean toBool(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() != 0;
        }
        return Boolean.parseBoolean(value.toString());
    }

    /** 数字转 Integer，其它（含 null）返回 null。 */
    static Integer toIntOrNull(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : null;
    }

    /** 数组 → 逗号分隔字符串（非数组原样/转字符串）。 */
    static String joinTags(Object tags) {
        if (tags instanceof List) {
            StringBuilder joined = new StringBuilder();
            for (Object tag : (List<?>) tags) {
                if (joined.length() > 0) {
                    joined.append(',');
                }
                joined.append(tag);
            }
            return joined.toString();
        }
        return tags == null ? null : tags.toString();
    }

    /** 逗号分隔字符串 → 数组。 */
    static List<String> tagsToList(Object tags) {
        List<String> result = new ArrayList<>();
        if (tags == null || tags.toString().isEmpty()) {
            return result;
        }
        for (String tag : tags.toString().split(",")) {
            result.add(tag);
        }
        return result;
    }

    /**
     * 便签颜色 token：**调色板可配置**（见基础配置 `note.colors`），后端不认识具体颜色，
     * 只做字符白名单（英数 / 下划线 / 连字符，≤24），非法回落 yellow——加颜色只改前端配置。
     */
    static String color(Object value) {
        String color = value == null ? null : value.toString().trim();
        return color != null && color.matches("[A-Za-z0-9_-]{1,24}") ? color : "yellow";
    }

    /** 卡片 key：项目 slug 大写 + '-' + id（如 PAY-128）。 */
    static String key(String slug, Object id) {
        return slug.toUpperCase(Locale.ROOT) + "-" + id;
    }

    /** 数字或数字字符串转 Long，其它返回 null。 */
    static Long toLongOrNull(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value == null) {
            return null;
        }
        String text = value.toString().trim();
        return text.matches("-?\\d+") ? Long.parseLong(text) : null;
    }

    /**
     * 校验画布属于**本项目（任何工作类型）**且未删——「当前项目」这个**只读查看方式**用
     * （便签墙只能建在个人或工作类型下，项目视图是把各工作类型的画布聚合来看）。
     */
    static Long canvasIdInProject(ScriptContext ctx, long projectId, Object raw) {
        Long id = toLongOrNull(raw);
        if (id == null) {
            return null;
        }
        return ctx.db.one(ctx.sql("project-board.canvas.idInProject"),
                Arrays.asList(id, projectId)) == null ? null : id;
    }

    /** 校验便签墙画布 id：必须属于**本项目 + 本作用域**且未删；非法返回 null。 */
    static Long canvasId(ScriptContext ctx, long projectId, Object raw) {
        Long id = toLongOrNull(raw);
        if (id == null) {
            return null;
        }
        return ctx.db.one(ctx.sql("project-board.canvas.id"),
                Arrays.asList(id, projectId, scopeWorkType(ctx))) == null ? null : id;
    }

    /** 取本工作空间的**第一个**便签墙；一个都没有就建一个「默认便签墙」（幂等）。 */
    static long defaultCanvasId(ScriptContext ctx, long projectId, String workType) {
        Map<String, Object> row = ctx.db.one(ctx.sql("project-board.canvas.first"),
                Arrays.asList(projectId, workType));
        if (row != null) {
            return ((Number) row.get("id")).longValue();
        }
        String now = ctx.now();
        ctx.db.insert(ctx.sql("project-board.canvas.insertDefault"),
                Arrays.asList(projectId, workType, DEFAULT_CANVAS, now, now));
        Map<String, Object> created = ctx.db.one(ctx.sql("project-board.canvas.idByName"),
                Arrays.asList(projectId, workType, DEFAULT_CANVAS));
        return ((Number) created.get("id")).longValue();
    }

    /**
     * 记一条**卡片活动**（H-15，`pm_todo_activity`）：写入侧的调用方只给「事件 + 一句说明」，
     * 详情页按时间倒序展示。**只记结构化事件，不记字段差异**——够扫读即可，不做全量审计。
     */
    static void recordActivity(ScriptContext ctx, long todoId, String kind, String detail) {
        ctx.db.insert(ctx.sql("project-board.todoActivity.insert"),
                Arrays.asList(ctx.requireProjectId(), ctx.requireWorkType(), todoId, kind, detail,
                        ctx.user == null ? null : ctx.user.get("username"), ctx.now()));
    }

    /**
     * 广播看板域事件 `board.todo.changed`（H-15）：写入侧（建卡 / 移动 / 编辑 / 评论）各调一次，
     * 订阅方（如 {@link TodoWebhookHandler}）据 `event` 决定是否投递。**载荷只带可读字段**，订阅方不跨插件回查。
     */
    static void publishTodo(ScriptContext ctx, String event, long todoId, Object title, String detail) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", event);
        payload.put("todoId", todoId);
        payload.put("projectId", ctx.requireProjectId());
        payload.put("workType", ctx.requireWorkType());
        payload.put("key", key((String) ctx.project.get("slug"), todoId));
        if (title != null) {
            payload.put("title", title);
        }
        if (detail != null) {
            payload.put("detail", detail);
        }
        if (ctx.user != null && ctx.user.get("username") != null) {
            payload.put("operator", ctx.user.get("username"));
        }
        ctx.publish("board.todo.changed", payload);
    }
}
