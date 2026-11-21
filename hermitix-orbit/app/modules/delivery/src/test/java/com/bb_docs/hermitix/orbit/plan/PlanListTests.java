package com.bb_docs.hermitix.orbit.plan;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 计划**列表**（{@link PlanList}）：分页 + 五个过滤维度（关键词 / 状态 / 环境 / 创建人 / 迭代）。
 *
 * <p>钉的是三件事：① **过滤维度各管各的**——五个维度是「与」的关系，拼错一个就把别的过滤弄丢；
 * ② **隔离**——只列本项目 + 本工作类型的计划（别人的工作类型不该混进来）；
 * ③ **对外形状**——{@code caseIds} 还原成数组 + {@code caseCount}、排期缺省由创建日期推出来。</p>
 *
 * <p>形态：真 SQLite + 真 SQL 目录，处理器层直调（不经网）。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
class PlanListTests extends PlanTestBase {

    /** 基础列表：只列本项目 + 本工作类型的计划，按 id 倒序。 */
    @Test
    void listsPlansOfTheCurrentProjectAndWorkType() {
        long first = insertPlan("计划甲", "DRAFT", "MANUAL", null);
        long second = insertPlan("计划乙", "ACTIVE", "CRON", "* * * * * ?");
        // 别人的工作类型 → 不该列出来
        db.insert("insert into test_plan (project_id, work_type, name, status, schedule_type, creator, "
                + "create_time, is_deleted) values (?, ?, ?, 'DRAFT', 'MANUAL', 'bob', '2026-11-01 09:00:00', 0)",
                List.of(PROJECT, "performance", "别人的计划"));
        // 别的项目 → 也不该列出来
        db.insert("insert into test_plan (project_id, work_type, name, status, schedule_type, creator, "
                + "create_time, is_deleted) values (?, ?, ?, 'DRAFT', 'MANUAL', 'bob', '2026-11-01 09:00:00', 0)",
                List.of(99L, WORK_TYPE, "别的项目的计划"));

        Map<String, Object> result = data(new PlanList().handle(context("GET", null)));

        List<Map<String, Object>> rows = rows(result);
        assertEquals(2, rows.size(), "只列本项目 + 本工作类型的两条");
        assertEquals(second, id(rows.get(0)), "按 id 倒序");
        assertEquals(first, id(rows.get(1)));
    }

    /** **关键词**过滤：命中名称或描述都算（两个 like 是「或」）。 */
    @Test
    void keywordMatchesNameOrDescription() {
        insertPlan("冒烟计划", "DRAFT", "MANUAL", null);
        db.insert("insert into test_plan (project_id, work_type, name, description, status, schedule_type, "
                + "creator, create_time, is_deleted) values (?, ?, ?, ?, 'DRAFT', 'MANUAL', 'alice', "
                + "'2026-11-01 09:00:00', 0)",
                List.of(PROJECT, WORK_TYPE, "别的名字", "描述里有冒烟二字"));

        Map<String, Object> byName = data(new PlanList().handle(
                context("GET", null, Map.of("keyword", "冒烟计划"))));
        assertEquals(1, rows(byName).size(), "按名称命中一条");

        Map<String, Object> byDescription = data(new PlanList().handle(
                context("GET", null, Map.of("keyword", "冒烟二字"))));
        assertEquals(1, rows(byDescription).size(), "按描述也命中同一条");
    }

    /** **状态**过滤：只列该状态的。 */
    @Test
    void statusFilterKeepsOnlyThatStatus() {
        insertPlan("草稿", "DRAFT", "MANUAL", null);
        insertPlan("生效的", "ACTIVE", "MANUAL", null);

        Map<String, Object> result = data(new PlanList().handle(
                context("GET", null, Map.of("status", "ACTIVE"))));

        assertEquals(1, rows(result).size(), "只列 ACTIVE");
        assertEquals("生效的", rows(result).get(0).get("name"));
    }

    /** **环境**过滤：只列该环境的。 */
    @Test
    void environmentFilterKeepsOnlyThatEnvironment() {
        insertPlan("测试环境的", "DRAFT", "MANUAL", null);
        db.insert("insert into test_plan (project_id, work_type, name, environment, status, schedule_type, "
                + "creator, create_time, is_deleted) values (?, ?, ?, ?, 'DRAFT', 'MANUAL', 'alice', "
                + "'2026-11-01 09:00:00', 0)",
                List.of(PROJECT, WORK_TYPE, "预发的", "预发环境"));

        Map<String, Object> result = data(new PlanList().handle(
                context("GET", null, Map.of("environment", "预发环境"))));

        assertEquals(1, rows(result).size(), "只列预发环境的");
        assertEquals("预发的", rows(result).get(0).get("name"));
    }

    /** **创建人**过滤：只列该创建人的。 */
    @Test
    void creatorFilterKeepsOnlyThatCreator() {
        insertPlan("alice 建的", "DRAFT", "MANUAL", null);
        db.insert("insert into test_plan (project_id, work_type, name, status, schedule_type, creator, "
                + "create_time, is_deleted) values (?, ?, ?, 'DRAFT', 'MANUAL', 'bob', '2026-11-01 09:00:00', 0)",
                List.of(PROJECT, WORK_TYPE, "bob 建的"));

        Map<String, Object> result = data(new PlanList().handle(
                context("GET", null, Map.of("creator", "bob"))));

        assertEquals(1, rows(result).size(), "只列 bob 建的");
        assertEquals("bob 建的", rows(result).get(0).get("name"));
    }

    /** **迭代**过滤：只列归到该迭代的计划（需求 29-7，归属存扩展表）。 */
    @Test
    void iterationFilterKeepsOnlyPlansOfThatIteration() {
        long iterationId = insertIteration("迭代一");
        long planId = insertPlan("在迭代里的", "DRAFT", "MANUAL", null);
        insertPlan("不在迭代里的", "DRAFT", "MANUAL", null);
        db.insert("insert into plan_iteration (plan_id, iteration_id, update_time) values (?, ?, ?)",
                List.of(planId, iterationId, "2026-11-01 09:00:00"));

        Map<String, Object> result = data(new PlanList().handle(
                context("GET", null, Map.of("iterationId", String.valueOf(iterationId)))));

        assertEquals(1, rows(result).size(), "只列归到该迭代的");
        assertEquals(planId, id(rows(result).get(0)));
    }

    /** **多维度叠加**：与的关系——同时按状态与创建人筛。 */
    @Test
    void filtersCombineWithAnd() {
        insertPlan("符合的", "ACTIVE", "MANUAL", null);
        insertPlan("状态不符", "DRAFT", "MANUAL", null);
        db.insert("insert into test_plan (project_id, work_type, name, status, schedule_type, creator, "
                + "create_time, is_deleted) values (?, ?, ?, 'ACTIVE', 'MANUAL', 'bob', '2026-11-01 09:00:00', 0)",
                List.of(PROJECT, WORK_TYPE, "创建人不符"));

        Map<String, Object> result = data(new PlanList().handle(
                context("GET", null, Map.of("status", "ACTIVE", "creator", "alice"))));

        assertEquals(1, rows(result).size(), "状态与创建人都对才留下");
        assertEquals("符合的", rows(result).get(0).get("name"));
    }

    /** **空值参数**当作没给（空串不当作过滤条件）。 */
    @Test
    void blankFilterValuesAreIgnored() {
        insertPlan("计划甲", "DRAFT", "MANUAL", null);

        Map<String, Object> result = data(new PlanList().handle(
                context("GET", null, Map.of("keyword", "", "status", "", "environment", "", "creator", ""))));

        assertEquals(1, rows(result).size(), "空串过滤参数不生效，列出全部");
    }

    /** **分页**：pageNum / pageSize 生效，total 是过滤后的总数。 */
    @Test
    void pagingIsAppliedAndTotalCountsAllMatches() {
        for (int i = 0; i < 5; i++) {
            insertPlan("计划" + i, "DRAFT", "MANUAL", null);
        }

        Map<String, Object> result = data(new PlanList().handle(
                context("GET", null, Map.of("pageNum", "2", "pageSize", "2"))));

        assertEquals(2, rows(result).size(), "第二页两条");
        assertEquals(5L, ((Number) result.get("total")).longValue(), "total 是过滤后的总数");
        assertEquals(2L, ((Number) result.get("pageSize")).longValue());
    }

    /** **对外形状**：`caseIds` 还原成数组 + `caseCount`；排期缺省由创建日期推出来。 */
    @Test
    void rowsAreDecoratedAndScheduleDefaultsAreFilled() {
        insertPlan("计划甲", "DRAFT", "MANUAL", null);

        Map<String, Object> result = data(new PlanList().handle(context("GET", null)));

        Map<String, Object> row = rows(result).get(0);
        assertEquals(List.of(1L, 2L), row.get("caseIds"), "库里逗号串还原成数组");
        assertEquals(2L, ((Number) row.get("caseCount")).longValue());
        assertEquals("2026-11-01", row.get("startDate"), "排期缺省取创建日期");
        assertEquals("2026-11-08", row.get("endDate"), "结束日期缺省 = 开始 + 7 天");
    }

    /** **已设排期**时不用缺省值（计划 vs 实际排期以人工填的为准）。 */
    @Test
    void explicitScheduleWins() {
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);
        db.insert("insert into plan_schedule (plan_id, start_date, end_date) values (?, ?, ?)",
                List.of(planId, "2026-12-01", "2026-12-20"));

        Map<String, Object> result = data(new PlanList().handle(context("GET", null)));

        Map<String, Object> row = rows(result).get(0);
        assertEquals("2026-12-01", row.get("startDate"));
        assertEquals("2026-12-20", row.get("endDate"));
    }

    /** **排期里的开始日期不是日期** → 结束日期回落成开始日期（不炸、不算成 7 天后）。 */
    @Test
    void unparsableScheduleStartFallsBackToItself() {
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);
        db.insert("insert into plan_schedule (plan_id, start_date, end_date) values (?, ?, ?)",
                List.of(planId, "待定", "待定"));

        Map<String, Object> result = data(new PlanList().handle(context("GET", null)));

        Map<String, Object> row = rows(result).get(0);
        assertEquals("待定", row.get("startDate"));
        assertEquals("待定", row.get("endDate"), "算不出 +7 天 → 原样回落");
    }

    /** **软删**的计划不列出来。 */
    @Test
    void softDeletedPlansAreNotListed() {
        long planId = insertPlan("删了的", "DRAFT", "MANUAL", null);
        db.execute("update test_plan set is_deleted = 1 where id = ?", List.of(planId));

        Map<String, Object> result = data(new PlanList().handle(context("GET", null)));

        assertTrue(rows(result).isEmpty(), "软删的计划不列");
    }

    // ── 助手 ────────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("list");
    }

    private static long id(Map<String, Object> row) {
        return ((Number) row.get("id")).longValue();
    }
}
