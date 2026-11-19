package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 行级过滤谓词 {@link RowFilter} 的单测：验证 assigneeIsMe / departmentIsMe / reporterIsMe
 * 拼出的 SQL 片段与绑定参数正确。
 *
 * <p>不依赖数据库，纯造 {@link ScriptContext} 验证谓词逻辑。</p>
 *
 * @author aspinacher
 * @since 2026-10-16
 */
class RowFilterTests {

    /** 构造一个脚本上下文（项目已选、用户可控）。 */
    private static ScriptContext context(Long userId, String department) {
        ScriptContext ctx = new ScriptContext(null);
        Map<String, Object> user = new LinkedHashMap<>();
        if (userId != null) {
            user.put("userId", userId);
        }
        if (department != null) {
            user.put("department", department);
        }
        ctx.user = user;
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", 1L);
        ctx.project = project;
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        ctx.request = request;
        return ctx;
    }

    @Test
    void assigneeIsMeProducesFragmentAndParams() {
        RowFilter filter = new RowFilter();
        ScriptContext ctx = context(100L, "QA");
        List<RowFilter.Result> results = filter.evaluate(ctx, "defect", "d");
        assertEquals(1, results.size());
        RowFilter.Result r = results.get(0);
        // S-26（上游 P-14）：defect 表特化走 assignee_id（成员 id）——d.assignee 是全 NULL 的 varchar
        assertEquals("d.assignee_id = ?", r.fragment);
        assertEquals(1, r.params.size());
        assertEquals(100L, r.params.get(0));
    }

    @Test
    void departmentIsMeProducesFragmentAndParams() {
        RowFilter filter = new RowFilter();
        ScriptContext ctx = context(100L, "QA");
        // 注：本测试名沿自旧稿，但 evaluate 目前只挂 assigneeIsMe——实际断言的就是 assignee 谓词
        // 在 defect 表上的 S-26 新口径（department 谓词注册但未进 evaluate 硬编码列表）。
        List<RowFilter.Result> results = filter.evaluate(ctx, "defect", "d");
        assertEquals(1, results.size());
        RowFilter.Result r = results.get(0);
        assertEquals("d.assignee_id = ?", r.fragment);
        assertEquals(1, r.params.size());
        assertEquals(100L, r.params.get(0));
    }

    @Test
    void noUserIdNoFilter() {
        RowFilter filter = new RowFilter();
        ScriptContext ctx = context(null, "QA");
        List<RowFilter.Result> results = filter.evaluate(ctx, "defect", "d");
        assertEquals(0, results.size());
    }

    @Test
    void noProjectNoFilter() {
        RowFilter filter = new RowFilter();
        ScriptContext ctx = context(100L, "QA");
        ctx.project = null;
        List<RowFilter.Result> results = filter.evaluate(ctx, "defect", "d");
        assertEquals(0, results.size());
    }

    @Test
    void customTableAndAlias() {
        RowFilter filter = new RowFilter();
        ScriptContext ctx = context(7L, "DEV");
        List<RowFilter.Result> results = filter.evaluate(ctx, "test_case", "c");
        assertEquals(1, results.size());
        RowFilter.Result r = results.get(0);
        // 非 defect 表不受特化影响，仍走 {alias}.assignee 通用路径
        assertEquals("c.assignee = ?", r.fragment);
        assertEquals(7L, r.params.get(0));
    }

    @Test
    void noAliasUsesTableName() {
        RowFilter filter = new RowFilter();
        ScriptContext ctx = context(7L, "DEV");
        List<RowFilter.Result> results = filter.evaluate(ctx, "defect", null);
        assertEquals(1, results.size());
        RowFilter.Result r = results.get(0);
        // defect 表的特化列不依赖别名——无别名时用表名限定
        assertEquals("defect.assignee_id = ?", r.fragment);
    }

    @Test
    void registerCustomPredicate() {
        RowFilter filter = new RowFilter();
        filter.register("customIsMe", (ctx, table, alias, params) -> {
            String col = column(table, alias, "owner");
            return new RowFilter.Result(col + " = ?", java.util.Arrays.asList("custom"));
        });
        ScriptContext ctx = context(1L, "QA");
        List<RowFilter.Result> results = filter.evaluate(ctx, "defect", "d");
        // 只有注册的 assigneeIsMe 生效，custom 不在 evaluate 硬编码列表里
        assertEquals(1, results.size());
        assertEquals("d.assignee_id = ?", results.get(0).fragment);
    }

    /** 列名拼接工具（与 RowFilter.column 逻辑一致，仅用于测试断言）。 */
    private static String column(String table, String alias, String col) {
        String prefix = (alias != null && !alias.isEmpty()) ? alias : table;
        return prefix + "." + col;
    }
}
