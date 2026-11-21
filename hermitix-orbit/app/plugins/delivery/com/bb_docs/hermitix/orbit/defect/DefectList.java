package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 缺陷列表（`GET .../defects`，需 `defect:view`）——**当前工作类型**。
 *
 * <p>数据按工作空间隔离；响应里**显式带出所属项目与系统**，便于列表上直接看出归属。
 * 「看整个项目的缺陷」是另一条路由（{@link DefectProjectList}，带更高权限）。</p>
 */
public class DefectList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return query(ctx, false);
    }

    /**
     * 列表查询：`allTypes=true` 时**忽略工作类型**（看整个项目），由 {@link DefectProjectList} 复用
     * （那条路由带更高的 `defect:view:project` 权限）。
     */
    static Object query(ScriptContext ctx, boolean allTypes) {
        long projectId = ctx.requireProjectId();

        List<Object> params = new ArrayList<>();
        params.add(projectId);
        String where = ctx.sql("defect.list.where");
        if (!allTypes) {
            where += ctx.sql("defect.list.whereType");
            params.add(ctx.requireWorkType());
        }
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("defect.list.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        for (String field : List.of("status", "severity", "module", "assignee")) {
            String value = ctx.request.param(field);
            if (value != null && !value.isEmpty()) {
                where += ctx.sql("defect.list.whereField") + field + ctx.sql("defect.list.whereFieldValue");
                params.add(value);
            }
        }
        // 扩展字段筛选：分类 / 处理人（成员 id）
        String category = ctx.request.param("category");
        if (category != null && !category.isEmpty()) {
            where += ctx.sql("defect.list.whereCategory");
            params.add(category);
        }
        String assigneeId = ctx.request.param("assigneeId");
        if (assigneeId != null && !assigneeId.isEmpty()) {
            where += ctx.sql("defect.list.whereAssigneeId");
            params.add(assigneeId);
        }
        // 结构性字段筛选：来源
        String source = ctx.request.param("source");
        if (source != null && !source.isEmpty()) {
            where += ctx.sql("defect.list.whereSource");
            params.add(source);
        }
        // 按关联对象筛选：refType（PERF_EXECUTION / CASE）+ refId
        String refType = ctx.request.param("refType");
        String refId = ctx.request.param("refId");
        if (refType != null && !refType.isEmpty() && refId != null && !refId.isEmpty()) {
            where += ctx.sql("defect.list.whereRef");
            params.add(refType);
            params.add(refId);
        }
        // 按迭代筛选（需求 29-7）：迭代归属存 defect.iteration_id
        String iterationId = ctx.request.param("iterationId");
        if (iterationId != null && !iterationId.isEmpty()) {
            where += ctx.sql("defect.list.whereIteration");
            params.add(iterationId);
        }

        // 数据级权限（行级过滤）：非平台管理员只看自己负责的缺陷（assignee = 当前用户）
        if (!ctx.isAdmin()) {
            for (com.bb_docs.hermitix.orbit.policy.RowFilter.Result r : ctx.rowFilter("defect", "d")) {
                where += " AND " + r.fragment;
                params.addAll(r.params);
            }
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("defect.list.list") + where + ctx.sql("defect.list.listOrder"),
                ctx.sql("defect.list.count") + where,
                params, ctx.getPageNum(), ctx.getPageSize());
        return ctx.ok(page);
    }
}
