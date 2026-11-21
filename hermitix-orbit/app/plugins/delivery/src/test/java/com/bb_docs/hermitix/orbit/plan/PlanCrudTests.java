package com.bb_docs.hermitix.orbit.plan;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 计划的**增删改查**（{@link PlanCreate} / {@link PlanUpdate} / {@link PlanDelete} / {@link PlanDetail} /
 * {@link PlanExecute} / {@link PlanSchedule}）。
 *
 * <p>钉的是三条业务规则：① **名称必填**——建与改都拦（空名计划在列表里没法认）；
 * ② **不存在一律 1004**——改/删/详情/触发/排期都先确认「这条计划在本项目本工作类型下存在」，
 * 不能跨项目误改；③ **状态流转**——`status` 只认白名单，未给或非法**保持原状态**（整体替换不该把状态改没）。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
class PlanCrudTests extends PlanTestBase {

    // ── 新建 ────────────────────────────────────────────────────────────

    /** 新建：初始 DRAFT，scheduleType 由 cron 是否为空推导，创建人取当前用户。 */
    @Test
    void createDerivesScheduleTypeAndCreator() {
        Map<String, Object> result = data(new PlanCreate().handle(
                context("POST", body("name", "新计划", "description", "说明", "caseIds", java.util.List.of(1, 2)))));

        long id = ((Number) result.get("id")).longValue();
        assertEquals("DRAFT", result.get("status"), "新建即草稿");
        Map<String, Object> row = db.one("select name, schedule_type, creator, case_ids from test_plan where id = ?",
                java.util.List.of(id));
        assertEquals("新计划", row.get("name"));
        assertEquals("MANUAL", row.get("schedule_type"), "没给 cron → MANUAL");
        assertEquals("alice", row.get("creator"), "创建人取当前用户");
        assertEquals("1,2", row.get("case_ids"), "关联用例数组存成逗号串");
    }

    /** 新建带 cron → scheduleType 是 CRON。 */
    @Test
    void createWithCronIsScheduled() {
        Map<String, Object> result = data(new PlanCreate().handle(
                context("POST", body("name", "定时计划", "cronExpression", "0 * * * * ?"))));

        long id = ((Number) result.get("id")).longValue();
        Map<String, Object> row = db.one("select schedule_type, cron_expression from test_plan where id = ?",
                java.util.List.of(id));
        assertEquals("CRON", row.get("schedule_type"));
        assertEquals("0 * * * * ?", row.get("cron_expression"));
    }

    /** 新建**名称空白** → 1001，不落库。 */
    @Test
    void createRequiresName() {
        assertEquals(1001, code(new PlanCreate().handle(context("POST", body("name", "   ")))),
                "空白名 → 1001");
        assertEquals(0L, db.count("select count(1) from test_plan"), "不落库");
    }

    /** 新建**匿名**时创建人为空（不写死成谁）。 */
    @Test
    void createWithoutUserLeavesCreatorNull() {
        Map<String, Object> result = data(new PlanCreate().handle(
                context("POST", body("name", "匿名建的"), new java.util.LinkedHashMap<>(),
                        new java.util.LinkedHashMap<>(), null)));

        long id = ((Number) result.get("id")).longValue();
        assertNull(db.one("select creator from test_plan where id = ?", java.util.List.of(id)).get("creator"),
                "没登录用户 → 创建人为空");
    }

    // ── 更新 ────────────────────────────────────────────────────────────

    /** 更新：整体替换字段，返回 id。 */
    @Test
    void updateReplacesFields() {
        long id = insertPlan("老名字", "DRAFT", "MANUAL", null);

        Map<String, Object> result = data(new PlanUpdate().handle(
                contextWithPath("PUT", body("name", "新名字", "description", "新说明",
                        "environment", "预发环境", "caseIds", java.util.List.of(3)), String.valueOf(id))));

        assertEquals(id, ((Number) result.get("id")).longValue());
        Map<String, Object> row = db.one("select name, environment, case_ids from test_plan where id = ?",
                java.util.List.of(id));
        assertEquals("新名字", row.get("name"));
        assertEquals("预发环境", row.get("environment"));
        assertEquals("3", row.get("case_ids"));
    }

    /** 更新**不存在的计划** → 1004。 */
    @Test
    void updateUnknownPlanIsRejected() {
        assertEquals(1004, code(new PlanUpdate().handle(
                contextWithPath("PUT", body("name", "随便"), "999"))), "不存在 → 1004");
    }

    /** 更新**名称空白** → 1001（整体替换也要有名字）。 */
    @Test
    void updateRequiresName() {
        long id = insertPlan("计划甲", "DRAFT", "MANUAL", null);

        assertEquals(1001, code(new PlanUpdate().handle(
                contextWithPath("PUT", body("name", "  "), String.valueOf(id)))), "空白名 → 1001");
    }

    /** 更新**给了合法状态** → 状态真的改过去（DRAFT → ACTIVE）。 */
    @Test
    void updateAppliesWhitelistedStatus() {
        long id = insertPlan("计划甲", "DRAFT", "MANUAL", null);

        new PlanUpdate().handle(contextWithPath("PUT", body("name", "计划甲", "status", "active"),
                String.valueOf(id)));

        assertEquals("ACTIVE", db.one("select status from test_plan where id = ?", java.util.List.of(id)).get("status"),
                "白名单内状态生效（大小写归一）");
    }

    /** 更新**未给状态** → 保持原状态（整体替换不该把状态悄悄改没）。 */
    @Test
    void updateKeepsStatusWhenNotGiven() {
        long id = insertPlan("计划甲", "ACTIVE", "MANUAL", null);

        new PlanUpdate().handle(contextWithPath("PUT", body("name", "计划甲"), String.valueOf(id)));

        assertEquals("ACTIVE", db.one("select status from test_plan where id = ?", java.util.List.of(id)).get("status"),
                "没给 status → 保持 ACTIVE");
    }

    /** 更新**非法状态** → 也保持原状态。 */
    @Test
    void updateKeepsStatusWhenIllegal() {
        long id = insertPlan("计划甲", "PAUSED", "MANUAL", null);

        new PlanUpdate().handle(contextWithPath("PUT", body("name", "计划甲", "status", "随便写的"),
                String.valueOf(id)));

        assertEquals("PAUSED", db.one("select status from test_plan where id = ?", java.util.List.of(id)).get("status"),
                "非法状态 → 保持原值");
    }

    /** 更新**带 cron** → scheduleType 变 CRON；**清空 cron** → 变回 MANUAL。 */
    @Test
    void updateDerivesScheduleTypeFromCron() {
        long id = insertPlan("计划甲", "ACTIVE", "MANUAL", null);

        new PlanUpdate().handle(contextWithPath("PUT",
                body("name", "计划甲", "cronExpression", "0 * * * * ?"), String.valueOf(id)));
        Map<String, Object> scheduled = db.one("select schedule_type, cron_expression from test_plan where id = ?",
                java.util.List.of(id));
        assertEquals("CRON", scheduled.get("schedule_type"), "给了 cron → CRON");

        new PlanUpdate().handle(contextWithPath("PUT",
                body("name", "计划甲", "cronExpression", "  "), String.valueOf(id)));
        assertEquals("MANUAL", db.one("select schedule_type from test_plan where id = ?",
                java.util.List.of(id)).get("schedule_type"), "空白 cron → 回到 MANUAL");
    }

    // ── 详情 / 删除 ─────────────────────────────────────────────────────

    /** 详情：带上 caseIds 数组与 caseCount。 */
    @Test
    void detailDecoratesCaseIds() {
        long id = insertPlan("计划甲", "DRAFT", "MANUAL", null);

        Map<String, Object> row = data(new PlanDetail().handle(
                contextWithPath("GET", null, String.valueOf(id))));

        assertEquals("计划甲", row.get("name"));
        assertEquals(java.util.List.of(1L, 2L), row.get("caseIds"));
        assertEquals(2L, ((Number) row.get("caseCount")).longValue());
    }

    /** 详情**不存在** → 1004。 */
    @Test
    void detailUnknownPlanIsRejected() {
        assertEquals(1004, code(new PlanDetail().handle(contextWithPath("GET", null, "999"))));
    }

    /** 删除：软删（行还在、`is_deleted` 置 1）。 */
    @Test
    void deleteIsSoft() {
        long id = insertPlan("计划甲", "DRAFT", "MANUAL", null);

        Map<String, Object> result = data(new PlanDelete().handle(
                contextWithPath("DELETE", null, String.valueOf(id))));

        assertEquals(Boolean.TRUE, result.get("deleted"));
        assertEquals(1L, db.count("select count(1) from test_plan"), "行还在（软删）");
        assertEquals(1L, ((Number) db.one("select is_deleted from test_plan where id = ?",
                java.util.List.of(id)).get("is_deleted")).longValue(), "标记已删");
    }

    /** 删除**不存在** → 1004。 */
    @Test
    void deleteUnknownPlanIsRejected() {
        assertEquals(1004, code(new PlanDelete().handle(contextWithPath("DELETE", null, "999"))));
    }

    // ── 触发执行 ────────────────────────────────────────────────────────

    /** 触发执行：登记一条 RUNNING 执行记录，操作人取当前用户，triggerType 缺省 MANUAL。 */
    @Test
    void executeRegistersARunningExecution() {
        long id = insertPlan("计划甲", "ACTIVE", "MANUAL", null);

        Map<String, Object> result = data(new PlanExecute().handle(
                contextWithPath("POST", body(), String.valueOf(id))));

        assertEquals("RUNNING", result.get("status"));
        long execId = ((Number) result.get("executionId")).longValue();
        Map<String, Object> row = db.one(
                "select plan_id, trigger_type, status, operator from plan_execution where id = ?",
                java.util.List.of(execId));
        assertEquals(id, ((Number) row.get("plan_id")).longValue());
        assertEquals("MANUAL", row.get("trigger_type"), "没给 triggerType → MANUAL");
        assertEquals("RUNNING", row.get("status"));
        assertEquals("alice", row.get("operator"), "操作人取当前用户");
    }

    /** 触发执行可**指定 triggerType**。 */
    @Test
    void executeHonoursExplicitTriggerType() {
        long id = insertPlan("计划甲", "ACTIVE", "MANUAL", null);

        new PlanExecute().handle(contextWithPath("POST", body("triggerType", "API"), String.valueOf(id)));

        assertEquals("API", db.one("select trigger_type from plan_execution").get("trigger_type"));
    }

    /** 触发**不存在**的计划 → 1004，不登记执行。 */
    @Test
    void executeUnknownPlanIsRejected() {
        assertEquals(1004, code(new PlanExecute().handle(contextWithPath("POST", body(), "999"))));
        assertEquals(0L, db.count("select count(1) from plan_execution"), "不登记执行");
    }

    // ── 排期 ────────────────────────────────────────────────────────────

    /** 排期：分别写**计划**（plan_schedule）与**实际 + 人工**（plan_actual）两张扩展表。 */
    @Test
    void scheduleWritesBothExtensionTables() {
        long id = insertPlan("计划甲", "ACTIVE", "MANUAL", null);

        Map<String, Object> result = data(new PlanSchedule().handle(
                contextWithPath("PUT", body("plannedStart", "2026-12-01", "plannedEnd", "2026-12-20",
                        "actualStart", "2026-12-02", "actualEnd", "2026-12-18", "effort", 5), String.valueOf(id))));

        assertEquals(Boolean.TRUE, result.get("updated"));
        Map<String, Object> planned = db.one("select start_date, end_date from plan_schedule where plan_id = ?",
                java.util.List.of(id));
        assertEquals("2026-12-01", planned.get("start_date"));
        assertEquals("2026-12-20", planned.get("end_date"));
        Map<String, Object> actual = db.one("select actual_start, actual_end, effort from plan_actual where plan_id = ?",
                java.util.List.of(id));
        assertEquals("2026-12-02", actual.get("actual_start"));
        assertEquals(5.0, ((Number) actual.get("effort")).doubleValue(), "人工（人天）");
    }

    /** 排期**二次设置** → 更新那两行，不新增。 */
    @Test
    void scheduleUpdatesInsteadOfInsertingAgain() {
        long id = insertPlan("计划甲", "ACTIVE", "MANUAL", null);

        new PlanSchedule().handle(contextWithPath("PUT", body("plannedStart", "2026-12-01",
                "plannedEnd", "2026-12-20"), String.valueOf(id)));
        new PlanSchedule().handle(contextWithPath("PUT", body("plannedStart", "2027-01-01",
                "plannedEnd", "2027-01-10"), String.valueOf(id)));

        assertEquals(1L, db.count("select count(1) from plan_schedule"), "仍是一行（改不是加）");
        assertEquals("2027-01-01", db.one("select start_date from plan_schedule where plan_id = ?",
                java.util.List.of(id)).get("start_date"));
    }

    /** 排期**不存在的计划** → 1004。 */
    @Test
    void scheduleUnknownPlanIsRejected() {
        assertEquals(1004, code(new PlanSchedule().handle(
                contextWithPath("PUT", body("plannedStart", "2026-12-01"), "999"))));
        assertTrue(db.count("select count(1) from plan_schedule") == 0, "不写排期");
    }
}
