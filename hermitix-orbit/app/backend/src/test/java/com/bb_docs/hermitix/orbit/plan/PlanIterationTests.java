package com.bb_docs.hermitix.orbit.plan;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 计划**归属迭代**（{@link PlanIteration}）与**迭代列表**（{@link PlanIterations}）。
 *
 * <p>钉的是三条业务规则：① **归属只对存在的迭代**——给了不存在的迭代 id 报 1004（否则归属会指向空气）；
 * ② **只对本项目的计划生效**——别人的计划跳过（不算 updated）；
 * ③ **清空归属**（{@code iterationId} 为空）= 删扩展表行，不是把字段写成 null。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
class PlanIterationTests extends PlanTestBase {

    /** 归到迭代：扩展表落一行，列表按迭代能筛到。 */
    @Test
    void assigningIterationWritesTheExtensionRow() {
        long iterationId = insertIteration("迭代一");
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);

        Map<String, Object> result = data(new PlanIteration().handle(
                context("POST", body("planIds", List.of(planId), "iterationId", iterationId))));

        assertEquals(1L, ((Number) result.get("updated")).longValue());
        assertEquals(1L, db.count("select count(1) from plan_iteration where plan_id = ?", List.of(planId)),
                "扩展表落一行");
    }

    /** 迭代**不存在** → 1004（不写归属）。 */
    @Test
    void unknownIterationIsRejected() {
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);

        Object result = new PlanIteration().handle(
                context("POST", body("planIds", List.of(planId), "iterationId", 9999L)));

        assertEquals(1004, code(result), "迭代不存在 → 1004");
        assertEquals(0L, db.count("select count(1) from plan_iteration"), "不写归属");
    }

    /** **没给 planIds** → 1001（要有计划才能设归属）。 */
    @Test
    void missingPlanIdsIsRejected() {
        long iterationId = insertIteration("迭代一");

        Object result = new PlanIteration().handle(
                context("POST", body("iterationId", iterationId)));

        assertEquals(1001, code(result), "没给 planIds → 1001");
    }

    /** **planIds 不是数组**（或数组里全是非数字）→ 1001。 */
    @Test
    void nonNumericPlanIdsAreRejected() {
        long iterationId = insertIteration("迭代一");

        Object result = new PlanIteration().handle(
                context("POST", body("planIds", List.of("abc", "xyz"), "iterationId", iterationId)));

        assertEquals(1001, code(result), "全是非数字 → 当作没给");
    }

    /** **planIds 里的非数字项被跳过**，数字项照常处理（不是整条报错）。 */
    @Test
    void nonNumericItemsAreSkippedButNumbersStillApply() {
        long iterationId = insertIteration("迭代一");
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);

        Map<String, Object> result = data(new PlanIteration().handle(
                context("POST", body("planIds", List.of("abc", planId), "iterationId", iterationId))));

        assertEquals(1L, ((Number) result.get("updated")).longValue(), "数字项照常处理");
    }

    /** **计划不存在** → 跳过，不算 updated（别的项目的计划也不该被改）。 */
    @Test
    void plansOutsideTheProjectAreSkipped() {
        long iterationId = insertIteration("迭代一");
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);
        db.insert("insert into test_plan (project_id, work_type, name, status, schedule_type, creator, "
                + "create_time, is_deleted) values (?, ?, ?, 'DRAFT', 'MANUAL', 'alice', '2026-11-01 09:00:00', 0)",
                List.of(99L, WORK_TYPE, "别的项目的计划"));

        Map<String, Object> result = data(new PlanIteration().handle(
                context("POST", body("planIds", List.of(planId), "iterationId", iterationId))));

        assertEquals(1L, ((Number) result.get("updated")).longValue(), "只算本项目的计划");
        assertEquals(0L, db.count("select count(1) from plan_iteration where plan_id != ?", List.of(planId)),
                "别的项目的计划没被写归属");
    }

    /** **改归属**（计划已有归属）→ 更新那一行，不新增。 */
    @Test
    void reassigningUpdatesTheExistingRow() {
        long first = insertIteration("迭代一");
        long second = insertIteration("迭代二");
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);
        db.insert("insert into plan_iteration (plan_id, iteration_id, update_time) values (?, ?, ?)",
                List.of(planId, first, "2026-11-01 09:00:00"));

        new PlanIteration().handle(context("POST", body("planIds", List.of(planId), "iterationId", second)));

        assertEquals(1L, db.count("select count(1) from plan_iteration"), "仍是一行（改不是加）");
        assertEquals(second, ((Number) db.one("select iteration_id from plan_iteration where plan_id = ?",
                List.of(planId)).get("iteration_id")).longValue(), "归属改成新迭代");
    }

    /** **清空归属**（{@code iterationId} 为空）→ 删掉扩展表行。 */
    @Test
    void nullIterationIdClearsTheOwnership() {
        long iterationId = insertIteration("迭代一");
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);
        db.insert("insert into plan_iteration (plan_id, iteration_id, update_time) values (?, ?, ?)",
                List.of(planId, iterationId, "2026-11-01 09:00:00"));

        Map<String, Object> result = data(new PlanIteration().handle(
                context("POST", body("planIds", List.of(planId), "iterationId", null))));

        assertEquals(1L, ((Number) result.get("updated")).longValue());
        assertEquals(0L, db.count("select count(1) from plan_iteration"), "清空 = 删行");
    }

    /** **字符串形式的 planIds / iterationId** 也认（前端可能传字符串）。 */
    @Test
    void stringIdsAreAccepted() {
        long iterationId = insertIteration("迭代一");
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);

        Map<String, Object> result = data(new PlanIteration().handle(
                context("POST", body("planIds", List.of(String.valueOf(planId)),
                        "iterationId", String.valueOf(iterationId)))));

        assertEquals(1L, ((Number) result.get("updated")).longValue(), "字符串数字照样解析");
    }

    /** **迭代列表**：只列本项目 + 未删除的迭代。 */
    @Test
    void iterationListOnlyShowsCurrentProject() {
        insertIteration("迭代一");
        insertIteration("迭代二");
        db.insert("insert into sys_project_iteration (project_id, name, status, create_time, is_deleted) "
                + "values (?, ?, 'PLANNED', '2026-11-01 09:00:00', 0)", List.of(99L, "别的项目的迭代"));
        db.insert("insert into sys_project_iteration (project_id, name, status, create_time, is_deleted) "
                + "values (?, ?, 'PLANNED', '2026-11-01 09:00:00', 1)", List.of(PROJECT, "删掉的迭代"));

        @SuppressWarnings("unchecked")
        Map<String, Object> envelope = (Map<String, Object>) new PlanIterations().handle(context("GET", null));
        // 注意：迭代列表返回的是**数组**（ctx.ok(list)），不是分页信封
        List<Map<String, Object>> rows = (List<Map<String, Object>>) envelope.get("data");
        assertEquals(2, rows.size(), "只列本项目且未删除的");
        assertTrue(rows.stream().allMatch(row -> "迭代一".equals(row.get("name"))
                || "迭代二".equals(row.get("name"))), "不含别的项目与已删除的");
    }
}
