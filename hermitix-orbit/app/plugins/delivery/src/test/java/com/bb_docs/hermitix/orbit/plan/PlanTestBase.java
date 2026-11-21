package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * plan 插件处理器层测试的**共用夹具**：真 SQLite + 真 plan 插件 SQL 目录 + 真内核表。
 *
 * <p>为什么要有它：plan 插件有 14 个处理器，每个都要「真项目上下文 + 真工作类型 + 真请求」才能跑；
 * 各写一遍就重复十几行、且容易漏掉某一处上下文设置。故抽到这里，各测试类只写**自己关心的语义**。</p>
 *
 * <p>三条约定：① **真库真 SQL**——不 mock（SQL 拼错、列名写错，正是这套夹具要钉出来的东西）；
 * ② **库文件落在 `target/` 下**（本地产物目录，随手可清），不往系统临时目录写；
 * ③ **SQL 目录按需装载**——目录是**全局静态状态**，别的测试类可能已装载过、也可能刚被清空，
 * 故先看 key 在不在，不在才装——否则会撞「SQL key 重复」。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class PlanTestBase {

    /** 项目 id（夹具里所有数据都归它）。 */
    static final long PROJECT = 1L;
    /** 工作类型（夹具里所有数据都是它）。 */
    static final String WORK_TYPE = "functional";

    Database database;
    DataAccess db;

    @BeforeAll
    void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("plan.exists")) {
            SqlCatalog.loadText("plan", Files.readString(
                    Path.of("app/plugins/delivery/sql/plan/plan.sql"), StandardCharsets.UTF_8));
        }
        Path root = Path.of("target", "plan-tests", getClass().getSimpleName()).toAbsolutePath();
        Files.createDirectories(root);
        Path file = root.resolve("plan.db");
        Files.deleteIfExists(file);
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + file.toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/delivery/db/migration/V208__plan_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    /** 每条用例前清空计划域与项目域的表，避免跨用例数据污染。 */
    @BeforeEach
    void cleanTables() {
        db.execute("delete from plan_execution");
        db.execute("delete from plan_iteration");
        db.execute("delete from plan_hook");
        db.execute("delete from plan_schedule");
        db.execute("delete from plan_actual");
        db.execute("delete from test_plan");
        db.execute("delete from sys_project_iteration");
        db.execute("delete from sys_project_member");
        db.execute("delete from sys_project");
    }

    // ── 上下文 ──────────────────────────────────────────────────────────

    /** 造一个带项目 / 工作类型 / 请求的上下文（默认登录用户 alice）。 */
    ScriptContext context(String method, Map<String, Object> body) {
        return context(method, body, new LinkedHashMap<>(), new LinkedHashMap<>(), "alice");
    }

    /** 造一个带查询参数的上下文。 */
    ScriptContext context(String method, Map<String, Object> body, Map<String, String> params) {
        return context(method, body, params, new LinkedHashMap<>(), "alice");
    }

    /** 造一个带路径变量的上下文（{@code pathVars} 里的 {@code id} 给计划详情 / 更新 / 删除用）。 */
    ScriptContext contextWithPath(String method, Map<String, Object> body, String pathId) {
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", pathId);
        return context(method, body, new LinkedHashMap<>(), pathVars, "alice");
    }

    /** 造一个带指定用户的上下文（{@code username} 为 null 表示匿名）。 */
    ScriptContext context(String method, Map<String, Object> body, Map<String, String> params,
                          Map<String, String> pathVars, String username) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = WORK_TYPE;
        if (username != null) {
            ctx.user = user(username, false);
        }
        ctx.request = request(method, body, params, pathVars);
        return ctx;
    }

    /** 造一个**跨项目**上下文（`MyExecutions` 这类口用：无项目、只有用户）。 */
    ScriptContext crossProjectContext(String username, boolean admin) {
        ScriptContext ctx = new ScriptContext(db);
        if (username != null) {
            ctx.user = user(username, admin);
        }
        ctx.request = request("GET", null, new LinkedHashMap<>(), new LinkedHashMap<>());
        return ctx;
    }

    /** 用户身份（{@code userId} 与 {@code roles} 是内核约定的字段名）。 */
    static Map<String, Object> user(String username, boolean admin) {
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", username);
        user.put("userId", 100L);
        user.put("roles", admin ? List.of("ADMIN") : new ArrayList<String>());
        return user;
    }

    /** 造一个请求。 */
    static ServerRequest request(String method, Map<String, Object> body,
                                 Map<String, String> params, Map<String, String> pathVars) {
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.body = body == null ? new LinkedHashMap<>() : body;
        request.params = params == null ? new LinkedHashMap<>() : params;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        return request;
    }

    // ── 数据夹具 ────────────────────────────────────────────────────────

    /** 插一条计划，返回其 id。 */
    long insertPlan(String name, String status, String scheduleType, String cron) {
        return db.insert("insert into test_plan (project_id, work_type, name, description, environment, "
                        + "case_ids, status, schedule_type, cron_expression, creator, create_time, is_deleted) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)",
                Arrays.asList(PROJECT, WORK_TYPE, name, "描述 " + name, "测试环境", "1,2",
                        status, scheduleType, cron, "alice", "2026-11-01 09:00:00"));
    }

    /** 插一条项目，返回其 id。 */
    long insertProject(String slug, String visibility) {
        return db.insert("insert into sys_project (system_id, name, slug, visibility, status, create_time, is_deleted) "
                        + "values (?, ?, ?, ?, 'ACTIVE', '2026-11-01 09:00:00', 0)",
                Arrays.asList(1L, "项目 " + slug, slug, visibility));
    }

    /** 插一条项目迭代，返回其 id。 */
    long insertIteration(String name) {
        return db.insert("insert into sys_project_iteration (project_id, name, code, status, start_date, "
                        + "create_time, is_deleted) values (?, ?, ?, 'PLANNED', '2026-11-01', '2026-11-01 09:00:00', 0)",
                Arrays.asList(PROJECT, name, name));
    }

    // ── 断言助手 ────────────────────────────────────────────────────────

    /** 取信封里的 {@code data}。 */
    @SuppressWarnings("unchecked")
    static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    /** 取信封里的错误码。 */
    @SuppressWarnings("unchecked")
    static int code(Object envelope) {
        return ((Number) ((Map<String, Object>) envelope).get("code")).intValue();
    }

    /** 造一个请求体（{@code Map.of} 不接受 null 值，故用 LinkedHashMap）。 */
    static Map<String, Object> body(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return map;
    }
}
