package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.ProjectMemberStore;
import com.bb_docs.hermitix.orbit.data.ProjectRoleAdminStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ProjectMemberRoutes} 的**路由层契约**（L2）：把路由注册进真 {@link Router}，按方法 + 路径
 * 匹配到处理函数后直调（不走 HTTP），配真 SQLite + 真 SQL 目录。
 *
 * <p>钉住的是**错误码**——这些码是前端的判据，也是排障的第一句话：写接口要
 * 「ADMIN 或该项目 MAINTAINER」（否则 1003）；成员增改的 4 条前置（非法用户 1001 / 非法角色 1001 /
 * 用户不存在 1004 / 已是成员 1005）；改删的「成员不存在 1004」；以及**创建者不可被移除**（1006）。
 * 编码写错一处，前端就会把「已存在」当成「服务挂了」。</p>
 *
 * <p>切换器（`GET /me/projects`）的筛选与排序见 {@link MyProjectsFilterTests}，此处不重复。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ProjectMemberRoutesTests {

    private static final long PROJECT = 7L;
    private static final long ADMIN = 1L;

    private static Database database;
    private static DataAccess db;
    private static Router router;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("project-member-routes-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("members.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));

        router = new Router();
        new ProjectMemberRoutes(new ProjectMemberStore(database)).register(router);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from sys_project_member");
        db.execute("delete from sys_user");
    }

    // ── 成员列表 ────────────────────────────────────────────────────────

    @Test
    void listMembersJoinsUsernameAndNickname() {
        long uid = user("alice", "爱丽丝", 1);
        db.execute("insert into sys_project_member (project_id, user_id, project_role, create_time)"
                + " values (?, ?, 'MAINTAINER', '2026-01-01 00:00:00')", List.of(PROJECT, uid));

        List<Map<String, Object>> rows = rows(call("GET",
                "/api/v1/projects/alpha/members", adminCtx(), Map.of()));
        assertEquals(1, rows.size());
        assertEquals("alice", rows.get(0).get("username"), "成员行要带用户名（下拉要用）");
        assertEquals("爱丽丝", rows.get(0).get("nickname"));
        assertEquals("MAINTAINER", rows.get(0).get("projectRole"));
    }

    // ── 添加成员 ────────────────────────────────────────────────────────

    @Test
    void addMemberRequiresProjectManage() {
        // 非管理员 + 项目角色不是 MAINTAINER → 拒绝（路由层权限门）
        assertEquals(1003, codeThrown(() -> call("POST", "/api/v1/projects/alpha/members",
                memberCtx("VIEWER", Map.of("userId", 2L)))));
    }

    @Test
    void addMemberRejectsInvalidUserId() {
        assertEquals(1001, codeThrown(() -> call("POST", "/api/v1/projects/alpha/members",
                adminCtx(Map.of("userId", 0)))), "userId ≤ 0 → 1001");
    }

    @Test
    void addMemberRejectsUnknownRole() {
        long uid = user("bob", "鲍勃", 1);
        assertEquals(1001, codeThrown(() -> call("POST", "/api/v1/projects/alpha/members",
                adminCtx(Map.of("userId", uid, "projectRole", "NOPE")))), "角色不在项目角色清单里 → 1001");
    }

    @Test
    void addMemberRejectsUnknownUser() {
        assertEquals(1004, codeThrown(() -> call("POST", "/api/v1/projects/alpha/members",
                adminCtx(Map.of("userId", 999999L)))), "用户不存在 → 1004");
    }

    @Test
    void addMemberRejectsDuplicateMember() {
        long uid = user("carol", "卡罗尔", 1);
        db.execute("insert into sys_project_member (project_id, user_id, project_role, create_time)"
                + " values (?, ?, 'VIEWER', '2026-01-01 00:00:00')", List.of(PROJECT, uid));
        assertEquals(1005, codeThrown(() -> call("POST", "/api/v1/projects/alpha/members",
                adminCtx(Map.of("userId", uid)))), "已是成员 → 1005（前端据此提示「已存在」而非「服务异常」）");
    }

    @Test
    void addMemberDefaultsRoleToFirstProjectRole() {
        long uid = user("dave", "戴夫", 1);
        Map<String, Object> result = data(call("POST", "/api/v1/projects/alpha/members",
                adminCtx(Map.of("userId", uid))));

        // 内置项目角色按 builtin desc, id 排 → MAINTAINER 在首位
        assertEquals(uid, ((Number) result.get("userId")).longValue());
        assertEquals("MAINTAINER", result.get("projectRole"), "不传 projectRole → 取角色清单首项");
        assertEquals(1, db.count("select count(*) from sys_project_member where project_id = ? and user_id = ?",
                List.of(PROJECT, uid)), "成员行已落库");
    }

    @Test
    void addMemberWithExplicitValidRolePersistsThatRole() {
        long uid = user("erin", "艾琳", 1);
        Map<String, Object> result = data(call("POST", "/api/v1/projects/alpha/members",
                adminCtx(Map.of("userId", uid, "projectRole", "  VIEWER  "))));
        assertEquals("VIEWER", result.get("projectRole"), "显式角色（去空白后）落库");
    }

    // ── 改成员角色 ──────────────────────────────────────────────────────

    @Test
    void updateMemberRejectsInvalidRole() {
        long uid = user("frank", "弗兰克", 1);
        db.execute("insert into sys_project_member (project_id, user_id, project_role, create_time)"
                + " values (?, ?, 'VIEWER', '2026-01-01 00:00:00')", List.of(PROJECT, uid));
        assertEquals(1001, codeThrown(() -> call("PUT", "/api/v1/projects/alpha/members/" + uid,
                adminCtx(Map.of("projectRole", "拿到权限")), Map.of("userId", String.valueOf(uid)))),
                "空 / 清单外角色 → 1001");
    }

    @Test
    void updateMemberRejectsMissingMember() {
        long uid = user("gina", "吉娜", 1);
        assertEquals(1004, codeThrown(() -> call("PUT", "/api/v1/projects/alpha/members/" + uid,
                adminCtx(Map.of("projectRole", "VIEWER")), Map.of("userId", String.valueOf(uid)))),
                "不是成员 → 1004");
    }

    @Test
    void updateMemberChangesRole() {
        long uid = user("hank", "汉克", 1);
        db.execute("insert into sys_project_member (project_id, user_id, project_role, create_time)"
                + " values (?, ?, 'VIEWER', '2026-01-01 00:00:00')", List.of(PROJECT, uid));

        Map<String, Object> result = data(call("PUT", "/api/v1/projects/alpha/members/" + uid,
                adminCtx(Map.of("projectRole", "CONTRIBUTOR")), Map.of("userId", String.valueOf(uid))));
        assertEquals("CONTRIBUTOR", result.get("projectRole"));
        assertEquals("CONTRIBUTOR", db.one(
                        "select project_role as role from sys_project_member where project_id = ? and user_id = ?",
                        List.of(PROJECT, uid)).get("role"), "改的是既有行，不是新插一行");
    }

    // ── 移除成员 ────────────────────────────────────────────────────────

    @Test
    void removeMemberRejectsProjectOwner() {
        // 项目创建者不可被移除——否则项目会失去它的 MAINTAINER
        assertEquals(1006, codeThrown(() -> call("DELETE", "/api/v1/projects/alpha/members/" + ADMIN,
                ownerProjectCtx(), Map.of("userId", String.valueOf(ADMIN)))));
    }

    @Test
    void removeMemberRejectsMissingMember() {
        assertEquals(1004, codeThrown(() -> call("DELETE", "/api/v1/projects/alpha/members/999",
                adminCtx(), Map.of("userId", "999"))));
    }

    @Test
    void removeMemberDeletesNonOwner() {
        long uid = user("iris", "艾瑞斯", 1);
        db.execute("insert into sys_project_member (project_id, user_id, project_role, create_time)"
                + " values (?, ?, 'VIEWER', '2026-01-01 00:00:00')", List.of(PROJECT, uid));

        assertEquals(Boolean.TRUE, data(call("DELETE", "/api/v1/projects/alpha/members/" + uid,
                adminCtx(), Map.of("userId", String.valueOf(uid)))).get("deleted"));
        assertEquals(0, db.count("select count(*) from sys_project_member where project_id = ? and user_id = ?",
                List.of(PROJECT, uid)));
    }

    // ── 用户检索（加成员时按用户名 / 昵称挑人） ─────────────────────────

    @Test
    void userOptionsOnlyReturnsEnabledUsers() {
        user("enabled-one", "在职", 1);
        user("disabled-one", "离职", 0);

        List<Map<String, Object>> rows = rows(call("GET", "/api/v1/users/options",
                adminCtx(), Map.of()));
        assertEquals(1, rows.size(), "只列启用的（禁用的人不能加进项目）");
        assertEquals(3, rows.get(0).size(), "只回 id / username / nickname，不带邮箱等敏感信息：" + rows.get(0));
    }

    @Test
    void userOptionsMatchesUsernameOrNickname() {
        user("zhang", "张三", 1);
        user("li", "李四", 1);

        List<Map<String, Object>> byName = rows(call("GET", "/api/v1/users/options",
                adminCtx("keyword", "zhang"), Map.of()));
        assertEquals(1, byName.size());
        assertEquals("zhang", byName.get(0).get("username"), "按用户名匹配");

        List<Map<String, Object>> byNickname = rows(call("GET", "/api/v1/users/options",
                adminCtx("keyword", "李"), Map.of()));
        assertEquals(1, byNickname.size());
        assertEquals("李四", byNickname.get(0).get("nickname"), "按昵称匹配（两路是 AND 到同一个 like）");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long user(String username, String nickname, int enabled) {
        return db.insert("insert into sys_user (username, password, nickname, enabled) values (?, 'x', ?, ?)",
                List.of(username, nickname, enabled));
    }

    /** 平台管理员上下文（isAdmin=true → 写接口的权限门直接通过）。 */
    private static ScriptContext adminCtx() {
        return adminCtx(Map.of(), null);
    }

    private static ScriptContext adminCtx(Map<String, Object> body) {
        return adminCtx(body, null);
    }

    private static ScriptContext adminCtx(String key, String value) {
        return adminCtx(Map.of(), Map.of(key, value));
    }

    /** 已登录但非管理员，项目角色由调用方给（验路由层权限门用）。 */
    private static ScriptContext memberCtx(String projectRole, Map<String, Object> body) {
        ScriptContext ctx = base(body);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", 2L);
        user.put("username", "member");
        user.put("roles", List.of("USER"));
        ctx.user = user;
        ctx.project.put("role", projectRole);
        return ctx;
    }

    /** 项目创建者即当前管理员：验「不能移除创建者」用。 */
    private static ScriptContext ownerProjectCtx() {
        ScriptContext ctx = adminCtx();
        ctx.project.put("ownerId", ADMIN);
        return ctx;
    }

    private static ScriptContext adminCtx(Map<String, Object> body, Map<String, String> params) {
        ScriptContext ctx = base(body);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", ADMIN);
        user.put("username", "admin");
        user.put("roles", List.of("ADMIN"));
        ctx.user = user;
        if (params != null) {
            ctx.request.params.putAll(params);
        }
        return ctx;
    }

    private static ScriptContext base(Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.body.putAll(body);
        ctx.request = request;
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        project.put("slug", "alpha");
        ctx.project = project;
        return ctx;
    }

    private static Object call(String method, String path, ScriptContext ctx) {
        return call(method, path, ctx, Map.of());
    }

    @SuppressWarnings("unchecked")
    private static Object call(String method, String path, ScriptContext ctx, Map<String, String> pathVars) {
        ctx.request.method = method;
        Map<String, Object> matched = router.match(method, path);
        assertTrue(matched != null, "路由未命中：" + method + " " + path);
        ctx.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        ctx.request.pathVars.putAll(pathVars);
        return ((ApiHandler) matched.get("handler")).handle(ctx);
    }

    /** 抛出的错误码（这些前置/权限都用异常路径）。 */
    private static int codeThrown(org.junit.jupiter.api.function.Executable action) {
        ApiException ex = assertThrows(ApiException.class, action);
        return ex.getCode();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> envelope(Object raw) {
        return (Map<String, Object>) raw;
    }

    /** 单对象端点的 `data`。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) envelope(raw).get("data");
    }

    /** 列表端点的 `data`（是数组，不是对象）。 */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) envelope(raw).get("data");
    }
}
