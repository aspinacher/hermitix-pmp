package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 行级过滤谓词注册表：在**请求处理脚本**里主动调用，把「只看本人 / 本部门」
 * 等行级过滤条件拼接到查询的 WHERE 片段。
 *
 * <p>设计约定：
 * <ul>
 *   <li>谓词是**白名单函数**，参数化，不做 {@code eval}、不做自由 SQL——防注入、防误配。</li>
 *   <li>表名 / 列名由**调用方**（插件脚本）传入，来自受信配置而非前端用户输入；此处只拼接
 *       标识符与 `?` 占位符，参数值走参数化绑定。</li>
 *   <li>引擎只生成 WHERE 片段与绑定参数，**不执行**；由调用方脚本拼接到现有 where 语句里。</li>
 *   <li>与 {@link PolicyEngine} 并行但解耦：PolicyEngine 负责「允不允许访问接口」，RowFilter
 *       负责「能看到哪些行」。</li>
 * </ul>
 *
 * @author aspinacher
 * @since 2026-10-16
 */
public final class RowFilter {

    /** 单条行过滤结果：可拼到 WHERE 后的片段 + 绑定参数。 */
    public static final class Result {
        public final String fragment;   // 如 "defect.assignee = ?"
        public final List<Object> params;

        public Result(String fragment, List<Object> params) {
            this.fragment = fragment;
            this.params = params;
        }
    }

    /** 谓词白名单：名 → 实现。 */
    public interface Predicate {
        /**
         * @param ctx     脚本上下文（db / request / user / project / workType）
         * @param table   被操作实体表名，如 {@code defect}
         * @param alias   表别名，如 {@code d}（可为空，表示直接用表名）
         * @param params  规则参数（已反序列化为 Map；可能为 null）
         * @return 可拼到 WHERE 后的片段 + 绑定参数；返回 null 表示该谓词不适用（不加过滤）
         */
        Result test(ScriptContext ctx, String table, String alias, Map<String, Object> params);
    }

    private final Map<String, Predicate> predicates = new LinkedHashMap<>();

    public RowFilter() {
        registerBuiltins();
    }

    /** 可被外部扩展的谓词注册。 */
    public void register(String name, Predicate predicate) {
        predicates.put(name, predicate);
    }

    private void registerBuiltins() {
        // 责任人已设置：当前用户 userId。**列按表分派**（S-26 / 上游 P-14）：
        // defect 的归属列是 assignee_id（成员 id，重构期由 defect_ext 并入主表）；其余表用 {alias}.assignee。
        register("assigneeIsMe", (ctx, table, alias, params) -> {
            Long userId = currentUserId(ctx);
            if (userId == null) {
                return null; // 无法确定当前用户，不加过滤（放行）
            }
            String col = "defect".equals(table)
                    ? column(table, alias, "assignee_id") : column(table, alias, "assignee");
            return new Result(col + " = ?", java.util.Arrays.asList(userId));
        });

        // 部门已设置：{alias}.department = 当前用户 department
        register("departmentIsMe", (ctx, table, alias, params) -> {
            String department = currentDepartment(ctx);
            if (department == null) {
                return null;
            }
            String col = column(table, alias, "department");
            return new Result(col + " = ?", java.util.Arrays.asList(department));
        });

        // 复报人已设置：{alias}.reporter = 当前用户 userId（预留，MVP 先不强制）
        register("reporterIsMe", (ctx, table, alias, params) -> {
            Long userId = currentUserId(ctx);
            if (userId == null) {
                return null;
            }
            String col = column(table, alias, "reporter");
            return new Result(col + " = ?", java.util.Arrays.asList(userId));
        });
    }

    /**
     * 对给定表 / 别名求值，返回全部适用的行过滤片段（不管是否为空）。
     * 调用方自行拼接到 WHERE。
     *
     * <p>MVP 阶段：对 defect 表应用 assigneeIsMe（缺陷列表默认只看本人）。
     * 后续可按 rule 表配置动态决定应用哪些谓词；此处先固定 assigneeIsMe，保持最小改动。</p>
     */
    public List<Result> evaluate(ScriptContext ctx, String table, String alias) {
        Map<String, Object> project = ctx.project;
        if (project == null) {
            return java.util.List.of(); // 非项目级请求，不加行过滤
        }
        List<Result> results = new ArrayList<>();
        Predicate p = predicates.get("assigneeIsMe");
        if (p != null) {
            Result r = p.test(ctx, table, alias, null);
            if (r != null) {
                results.add(r);
            }
        }
        return results;
    }

    // ---------------- 私有工具 ----------------

    private Long currentUserId(ScriptContext ctx) {
        Map<String, Object> user = ctx.user == null ? null : ctx.user;
        if (user == null) {
            return null;
        }
        Object uid = user.get("userId");
        return uid instanceof Number ? ((Number) uid).longValue() : null;
    }

    private String currentDepartment(ScriptContext ctx) {
        Map<String, Object> user = ctx.user == null ? null : ctx.user;
        if (user == null) {
            return null;
        }
        Object dept = user.get("department");
        return dept == null ? null : dept.toString();
    }

    private static String column(String table, String alias, String col) {
        String prefix = (alias != null && !alias.isEmpty()) ? alias : table;
        return prefix + "." + col;
    }
}
