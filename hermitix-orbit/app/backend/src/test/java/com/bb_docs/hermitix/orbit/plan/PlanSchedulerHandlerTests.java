package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 定时计划的**处理器层**（{@link PlanScheduler#handle}）：到点就登记一条执行记录。
 *
 * <p>{@link PlanSchedulerTests} 只钉了纯函数 {@code due()}；本类钉的是**处理器入口**那条路：
 * 真 SQLite + 真 plan 插件的 SQL 目录 + 真 {@code test_plan} / {@code plan_execution} 表——
 * 计划到点 → 落一条 {@code trigger_type='SCHEDULE'}、**操作人为空（系统触发）** 的执行记录。</p>
 *
 * <p>「操作人为空」是关键语义：定时触发不是谁点的，不能记成某个用户。扫描**只认** ACTIVE 的 CRON 计划，
 * 且一条坏计划（非法 cron）不能拖垮整轮。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
class PlanSchedulerHandlerTests extends PlanTestBase {

    /** 跑一轮定时扫描。 */
    private void sweep() {
        new PlanScheduler().handle(new ScriptContext(db));
    }

    /** 计划**到点** → 登记一条执行记录（系统触发、操作人为空）。 */
    @Test
    void duePlanGetsAnExecutionRecord() {
        // cron 用「每秒一次」——判定窗口是一分钟，必然命中
        insertPlan("每分钟跑", "ACTIVE", "CRON", "* * * * * ?");

        sweep();

        List<Map<String, Object>> rows =
                db.list("select trigger_type, operator, status, plan_id from plan_execution");
        assertEquals(1, rows.size(), "到点的计划登记了一条执行记录");
        assertEquals("SCHEDULE", rows.get(0).get("trigger_type"), "触发类型是定时");
        assertNull(rows.get(0).get("operator"), "系统触发 → 操作人为空（不是谁点的）");
        assertEquals("RUNNING", rows.get(0).get("status"), "新登记的执行是运行中");
    }

    /** 计划**没到点** → 不登记执行记录。 */
    @Test
    void planNotDueGetsNoExecutionRecord() {
        // 一年才触发一次 → 不会命中判定窗口
        insertPlan("很久才跑", "ACTIVE", "CRON", "0 0 1 1 ? 2099");

        sweep();

        assertEquals(0L, db.count("select count(1) from plan_execution"), "没到点 → 不登记");
    }

    /** 计划**不是 ACTIVE**（DRAFT / PAUSED / ARCHIVED）→ 不跑（SQL 里已过滤）。 */
    @Test
    void inactivePlansAreNotRun() {
        insertPlan("草稿", "DRAFT", "CRON", "* * * * * ?");
        insertPlan("暂停", "PAUSED", "CRON", "* * * * * ?");
        insertPlan("归档", "ARCHIVED", "CRON", "* * * * * ?");

        sweep();

        assertEquals(0L, db.count("select count(1) from plan_execution"), "非 ACTIVE 的计划不跑");
    }

    /** 计划**不是 CRON 调度**（手动触发）→ 不跑。 */
    @Test
    void manualPlansAreNotRun() {
        insertPlan("手动跑", "ACTIVE", "MANUAL", null);

        sweep();

        assertEquals(0L, db.count("select count(1) from plan_execution"), "MANUAL 的计划不跑");
    }

    /** 计划**已软删** → 不跑。 */
    @Test
    void softDeletedPlansAreNotRun() {
        insertPlan("删了的", "ACTIVE", "CRON", "* * * * * ?");
        db.execute("update test_plan set is_deleted = 1");

        sweep();

        assertEquals(0L, db.count("select count(1) from plan_execution"), "软删的计划不跑");
    }

    /** cron **非法** → 跳过这条计划、**不抛**（一条坏计划不能拖垮整轮）。 */
    @Test
    void illegalCronDoesNotBreakTheSweep() {
        insertPlan("坏 cron", "ACTIVE", "CRON", "这不是 cron");

        sweep();

        assertEquals(0L, db.count("select count(1) from plan_execution"), "坏 cron → 不登记，也不抛");
    }

    /** 多个计划**混合**：只有到点的那几个登记。 */
    @Test
    void onlyDuePlansAmongManyGetRecords() {
        insertPlan("该跑的", "ACTIVE", "CRON", "* * * * * ?");
        insertPlan("不该跑的", "ACTIVE", "CRON", "0 0 1 1 ? 2099");
        insertPlan("草稿", "DRAFT", "CRON", "* * * * * ?");

        sweep();

        assertEquals(1L, db.count("select count(1) from plan_execution"), "只有到点且生效的那条登记了");
    }
}
