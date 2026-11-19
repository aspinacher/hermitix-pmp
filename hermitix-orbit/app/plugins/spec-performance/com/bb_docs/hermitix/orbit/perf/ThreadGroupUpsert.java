package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * **测试单元的增 / 改 / 删**（`POST .../scenarios/{id}/thread-groups`，需 `scenario:manage`）。
 *
 * <p><b>为什么要有这个口（S-217）</b>：测试单元（`perf_thread_group`）此前**只有一条来路**——
 * {@code ParseJmx} 解析 JMX 时带出线程组。这在 **JMX 引擎**下够用，但**非 JMX 引擎**
 * （k6 之类）**没有元件树、没有线程组** → 场景编排里那行「测试单元」**永远是空的**，
 * 用户只能自己加出 {@code 单元1} 这种**自动名**、没有默认值。
 * 「脚本管理页不支持多种压测引擎」落到具体症状就是这个：<b>换个引擎，脚本能编辑，压测配不了</b>。</p>
 *
 * <p>故补一条**引擎无关**的入口：任何引擎都能定义测试单元（名字 + 线程数 + 加载时长 + 持续时间）。
 * JMX 引擎解析出来的那些仍可照旧，但**不再是唯一来源**。</p>
 *
 * <p><b>为什么是「一条口做三件事」而不是三个口</b>：测试单元的增改删都是「按 id 操作一行」，
 * 拆三个口要多写三份路径声明与三段鉴权，而**语义上它们是一件事**（维护这个脚本的单元清单）。
 * 故一条 {@code POST} 按 {@code id} 有无分成「改 / 增」，另加 {@code op=delete} 删。</p>
 *
 * <p><b>命名说明</b>：接口路径沿用 {@code thread-groups}（对外路径不因改叫而变——那是打断
 * 正在跑的东西）；表名也沿用（重构期改结构才动表）。<b>界面上</b>叫「测试单元」
 * （S-217：JMeter 心智不外泄到别的引擎）。</p>
 */
public class ThreadGroupUpsert implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        Map<String, Object> body = ctx.request.body();
        String op = text(body.get("op"));

        if ("delete".equalsIgnoreCase(op)) {
            return remove(ctx, body);
        }

        Long id = idOf(body.get("id"));
        String name = text(body.get("name"));
        if (name == null) {
            return ctx.error(1001, "测试单元名不能为空");
        }

        // **同名不重复**：同一个场景里两个同名单元会让「按名选参与」分不清是哪一个
        // （`ThreadGroupSave` 按名字勾选）。故建 / 改之前查一次（改自己除外）。
        List<Map<String, Object>> existing = ctx.db.list(
                ctx.sql("spec-performance.threadGroup.idNameScoped"),
                Arrays.asList(scenarioId, projectId, workType));
        for (Map<String, Object> row : existing) {
            if (name.equals(String.valueOf(row.get("name"))) && !sameId(row, id)) {
                return ctx.error(1005, "该场景下已有同名测试单元：" + name);
            }
        }

        Integer threads = intOf(body.get("numThreads"));
        Integer rampUp = intOf(body.get("rampUpSec"));
        Integer duration = intOf(body.get("durationSec"));

        if (id != null) {
            // 改：只动这一行（**不动 selected**——那是「参与压测」的勾选态，
            // 由 `ThreadGroupSave` 按名单管，混在一起会互相覆盖）
            ctx.db.execute(ctx.sql("spec-performance.threadGroup.updateFields"), Arrays.asList(
                    name, threads, rampUp, duration, id));
            return ctx.ok(findById(ctx, scenarioId, projectId, workType, id));
        }

        // 增：**顺序**排在已有单元之后（order_index 递增）——界面按它排。
        long order = existing.size();
        ctx.db.insert(ctx.sql("spec-performance.threadGroup.insert"), Arrays.asList(
                scenarioId, name, threads, rampUp, duration, 1, order));

        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("spec-performance.threadGroup.listScoped"),
                Arrays.asList(scenarioId, projectId, workType));
        for (Map<String, Object> row : rows) {
            if (name.equals(String.valueOf(row.get("name")))) {
                return ctx.ok(row);
            }
        }
        return ctx.ok(Map.of("name", name));
    }

    /** 删一个单元（按 id）。 */
    private Object remove(ScriptContext ctx, Map<String, Object> body) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();
        Long id = idOf(body.get("id"));
        if (id == null) {
            return ctx.error(1001, "缺少测试单元 id");
        }
        // **先确认它属于这个场景**（别拿别的场景的 id 来删）
        Map<String, Object> row = findById(ctx, scenarioId, projectId, workType, id);
        if (row == null) {
            return ctx.error(1004, "测试单元不存在");
        }
        ctx.db.execute(ctx.sql("spec-performance.threadGroup.deleteOne"), Arrays.asList(id));
        return ctx.ok(Map.of("deleted", true, "id", id));
    }

    /** 按 id 取一行（带场景 / 项目 / 工作类型三重校验）。 */
    private static Map<String, Object> findById(ScriptContext ctx, long scenarioId, long projectId,
                                                String workType, long id) {
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("spec-performance.threadGroup.listScoped"),
                Arrays.asList(scenarioId, projectId, workType));
        for (Map<String, Object> row : rows) {
            Object rowId = row.get("id");
            if (rowId instanceof Number n && n.longValue() == id) {
                return row;
            }
        }
        return null;
    }

    /** 行里的 id 与给的是否同一个（改自己不算撞名）。 */
    private static boolean sameId(Map<String, Object> row, Long id) {
        Object rowId = row.get("id");
        return id != null && rowId instanceof Number n && n.longValue() == id.longValue();
    }

    /** 取文本（非空）。 */
    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
    }

    /** 取整数；给不了就 null（**不塞 0**——0 与「没配」不是一回事）。 */
    private static Integer intOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** 取 id（给不了就 null）。 */
    private static Long idOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
