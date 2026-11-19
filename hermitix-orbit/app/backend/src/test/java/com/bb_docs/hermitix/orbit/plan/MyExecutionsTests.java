package com.bb_docs.hermitix.orbit.plan;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **跨工作空间**的「正在执行的计划」（{@link MyExecutions}，`GET /api/v1/me/executions`）。
 *
 * <p>钉的是**可见性与内核一致**这条：只列 RUNNING 的执行；项目公开、或我是该项目成员才看得到；
 * **ADMIN 全量**（不加可见性过滤）。这一口与计划插件其它口不同——它**跨项目**，不看当前项目上下文。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
class MyExecutionsTests extends PlanTestBase {

    /** **匿名**（无用户）→ 1002。 */
    @Test
    void anonymousIsRejected() {
        assertEquals(1002, code(new MyExecutions().handle(crossProjectContext(null, false))),
                "未认证 → 1002");
    }

    /** **ADMIN 全量**：公开与私有项目的 RUNNING 执行都看得到。 */
    @Test
    void adminSeesAllProjects() {
        long pub = insertProject("pub", "PUBLIC");
        long priv = insertProject("priv", "PRIVATE");
        insertExecution(pub, insertPlanInProject(pub, "公开的"));
        insertExecution(priv, insertPlanInProject(priv, "私有的"));

        List<Map<String, Object>> rows = rows(new MyExecutions().handle(crossProjectContext("admin", true)));

        assertEquals(2, rows.size(), "ADMIN 跨项目全量");
    }

    /** **普通用户**：只看到**公开项目**的执行（私有项目且非成员 → 看不到）。 */
    @Test
    void nonAdminSeesPublicProjectsOnly() {
        long pub = insertProject("pub", "PUBLIC");
        long priv = insertProject("priv", "PRIVATE");
        insertExecution(pub, insertPlanInProject(pub, "公开的"));
        insertExecution(priv, insertPlanInProject(priv, "私有的"));

        List<Map<String, Object>> rows = rows(new MyExecutions().handle(crossProjectContext("bob", false)));

        assertEquals(1, rows.size(), "只看到公开项目的");
        assertEquals("公开的", rows.get(0).get("planName"));
    }

    /** **项目成员**：私有项目也看得到（成员身份放开可见性）。 */
    @Test
    void memberSeesTheirPrivateProject() {
        long priv = insertProject("priv", "PRIVATE");
        insertExecution(priv, insertPlanInProject(priv, "我参与的私有项目"));
        db.insert("insert into sys_project_member (project_id, user_id, project_role, create_time) "
                + "values (?, ?, 'CONTRIBUTOR', '2026-11-01 09:00:00')", Arrays.asList(priv, 100L));

        List<Map<String, Object>> rows = rows(new MyExecutions().handle(crossProjectContext("bob", false)));

        assertEquals(1, rows.size(), "成员看得到自己参与的私有项目");
    }

    /** 只看 **RUNNING**：已完成 / 失败的执行不列。 */
    @Test
    void onlyRunningExecutionsAreListed() {
        long pub = insertProject("pub", "PUBLIC");
        long planId = insertPlanInProject(pub, "公开的");
        insertExecution(pub, planId);
        // 一条已结束的执行
        db.insert("insert into plan_execution (project_id, work_type, plan_id, trigger_type, status, "
                        + "start_time, operator, create_time) values (?, 'functional', ?, 'MANUAL', 'SUCCESS', "
                        + "'2026-11-01 09:00:00', 'alice', '2026-11-01 09:00:00')",
                Arrays.asList(pub, planId));

        List<Map<String, Object>> rows = rows(new MyExecutions().handle(crossProjectContext("bob", false)));

        assertEquals(1, rows.size(), "只列 RUNNING");
        assertEquals("RUNNING", rows.get(0).get("status"));
    }

    /** **软删项目**的执行不列（即便 ADMIN、即便执行是 RUNNING）。 */
    @Test
    void executionsInSoftDeletedProjectAreHidden() {
        long pub = insertProject("pub", "PUBLIC");
        insertExecution(pub, insertPlanInProject(pub, "公开的"));
        db.execute("update sys_project set is_deleted = 1 where id = ?", Arrays.asList(pub));

        List<Map<String, Object>> rows = rows(new MyExecutions().handle(crossProjectContext("admin", true)));

        assertTrue(rows.isEmpty(), "软删项目的执行不列");
    }

    // ── 助手 ────────────────────────────────────────────────────────────

    /** 在指定项目下插一条计划，返回其 id。 */
    private long insertPlanInProject(long projectId, String name) {
        return db.insert("insert into test_plan (project_id, work_type, name, status, schedule_type, creator, "
                        + "create_time, is_deleted) values (?, ?, ?, 'ACTIVE', 'MANUAL', 'alice', "
                        + "'2026-11-01 09:00:00', 0)",
                Arrays.asList(projectId, WORK_TYPE, name));
    }

    /** 插一条 RUNNING 的执行记录。 */
    private void insertExecution(long projectId, long planId) {
        db.insert("insert into plan_execution (project_id, work_type, plan_id, trigger_type, status, start_time, "
                        + "operator, create_time) values (?, ?, ?, 'MANUAL', 'RUNNING', '2026-11-01 09:00:00', "
                        + "'alice', '2026-11-01 09:00:00')",
                Arrays.asList(projectId, WORK_TYPE, planId));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object envelope) {
        return (List<Map<String, Object>>) ((Map<String, Object>) envelope).get("data");
    }
}
