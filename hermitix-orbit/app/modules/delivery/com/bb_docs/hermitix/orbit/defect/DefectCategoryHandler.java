package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 缺陷类型字典（`GET/POST /api/v1/defect-categories`，`PUT/DELETE /api/v1/defect-categories/{id}`）。
 *
 * <p>**平台级**字典，按**工作类型**分组：不同工作类型各有自己的缺陷类型（阶段 29 需求 6）。
 * 读取某工作类型时若字典为空，则**种入默认类型**（环境 / 应用 / 数据库 / 配置 / 其他）——
 * 保证管理页与下拉首次打开就有内容，老数据里的 {@code defect.category} 文本不受影响
 * （字典只决定下拉候选，不做强校验）。</p>
 */
public class DefectCategoryHandler implements ApiHandler {

    /** 新工作类型的默认缺陷类型（与前端 `DEFAULT_CATEGORIES` 一致）。 */
    private static final List<String> DEFAULTS = List.of("环境", "应用", "数据库", "配置", "其他");

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        switch (method) {
            case "GET":
                return list(ctx);
            case "POST":
                return create(ctx);
            case "PUT":
                return update(ctx);
            case "DELETE":
                return delete(ctx);
            default:
                return ctx.error(1001, "不支持的方法：" + method);
        }
    }

    private Object list(ScriptContext ctx) {
        String workType = resolveType(ctx);
        if (workType == null) {
            return ctx.error(1001, "缺少工作类型（?workType=）");
        }
        seedIfEmpty(ctx, workType);
        return ctx.ok(ctx.db.list(
                ctx.sql("defect.category.list"),
                Arrays.asList(workType)));
    }

    private Object create(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String workType = body.get("workType") == null ? resolveType(ctx) : body.get("workType").toString();
        String name = text(body.get("name"));
        if (workType == null || workType.isEmpty()) {
            return ctx.error(1001, "缺少工作类型");
        }
        if (name == null) {
            return ctx.error(1001, "缺陷类型名称不能为空");
        }
        if (ctx.db.one(ctx.sql("defect.category.exists"),
                Arrays.asList(workType, name)) != null) {
            return ctx.error(1001, "该工作类型下已有同名缺陷类型：" + name);
        }
        Map<String, Object> max = ctx.db.one(
                ctx.sql("defect.category.nextOrder"),
                Arrays.asList(workType));
        int order = max == null ? 0 : ((Number) max.get("next")).intValue();
        String now = ctx.now();
        long id = ctx.db.insert(
                ctx.sql("defect.category.insert"),
                Arrays.asList(workType, name, text(body.get("color")), order,
                        boolInt(body.get("enabled"), 1), now, now));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("workType", workType);
        result.put("name", name);
        result.put("orderIndex", order);
        result.put("enabled", 1);
        return ctx.ok(result);
    }

    private Object update(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> current = ctx.db.one(
                ctx.sql("defect.category.get"),
                Arrays.asList(id));
        if (current == null) {
            return ctx.error(1003, "缺陷类型不存在");
        }
        Map<String, Object> body = ctx.request.body();
        // 名称可改：改了要防同类型重名（排除自己）
        String name = text(body.get("name"));
        String workType = String.valueOf(current.get("workType"));
        if (name != null && !name.equals(current.get("name"))
                && ctx.db.one(ctx.sql("defect.category.existsExcl"),
                Arrays.asList(workType, name, id)) != null) {
            return ctx.error(1001, "该工作类型下已有同名缺陷类型：" + name);
        }
        ctx.db.execute(
                ctx.sql("defect.category.update"),
                Arrays.asList(name == null ? current.get("name") : name, text(body.get("color")),
                        intOr(body.get("orderIndex"), 0), boolInt(body.get("enabled"), 1), ctx.now(), id));
        return ctx.ok(Map.of("id", id));
    }

    private Object delete(ScriptContext ctx) {
        long id = ctx.pathId();
        int updated = ctx.db.execute(
                ctx.sql("defect.category.softDelete"),
                Arrays.asList(ctx.now(), id));
        if (updated == 0) {
            return ctx.error(1003, "缺陷类型不存在");
        }
        return ctx.ok(Map.of("id", id));
    }

    /** 工作类型：优先 `?workType=`，否则取路径里的工作空间工作类型（平台路由下为 null）。 */
    private static String resolveType(ScriptContext ctx) {
        String fromQuery = ctx.request.param("workType");
        if (fromQuery != null && !fromQuery.isEmpty()) {
            return fromQuery;
        }
        return ctx.workType;
    }

    /** 首次读取某工作类型且字典为空时种入默认类型（普通插入：先查计数，无并发写场景）。 */
    private static void seedIfEmpty(ScriptContext ctx, String workType) {
        Map<String, Object> count = ctx.db.one(
                ctx.sql("defect.category.count"),
                Arrays.asList(workType));
        long n = count == null ? 0 : ((Number) count.get("n")).longValue();
        if (n > 0) {
            return;
        }
        String now = ctx.now();
        int order = 0;
        for (String name : DEFAULTS) {
            ctx.db.insert(ctx.sql("defect.category.insertDefault"),
                    Arrays.asList(workType, name, order++, now, now));
        }
    }

    private static String text(Object value) {
        return value == null || value.toString().isEmpty() ? null : value.toString();
    }

    private static int intOr(Object value, int fallback) {
        return value instanceof Number ? ((Number) value).intValue() : fallback;
    }

    private static int boolInt(Object value, int fallback) {
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean) {
            return ((Boolean) value) ? 1 : 0;
        }
        return "true".equalsIgnoreCase(value.toString()) || "1".equals(value.toString()) ? 1 : 0;
    }
}
