package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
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
 * {@link TenancyRoutes}（被测系统 / 项目）的**路由层契约**（L2）：真 {@link Router} + 真 SQLite + 真 SQL 目录，
 * 直调处理器。成员与切换器见 {@link ProjectMemberRoutesTests}，项目角色见 {@link ProjectRoleRoutesTests}。
 *
 * <p>钉住的是**标识（code/slug）的生成规则与唯一性**——它是对外 URL 与数据隔离的锚：
 * 名字给不出可用标识时回落生成（`sys…` / `p…`，不让创建失败）；显式给了却非法 / 撞车则 1001 / 1005
 * （前端要能区分「格式不对」与「已被占用」）；改系统 / 改项目时**不动**的字段保持原值，只在新值确与旧值
 * 不同时才查重。另钉「系统下还有项目不许删」「只有创建者或管理员能改系统」「项目必须归属某个系统」。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class TenancyRoutesTests {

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
        Path root = TestTemp.dir("tenancy-routes-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("tenancy.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));

        // 系统项目两族打真库；成员/角色键已收编 mapper，deleteProject/createProject 会 deref——给真 store
        router = new Router();
        new TenancyRoutes(null, null, null, null,
                new com.bb_docs.hermitix.orbit.data.ProjectMemberStore(database),
                new com.bb_docs.hermitix.orbit.data.ProjectRoleAdminStore(database),
                new com.bb_docs.hermitix.orbit.data.SystemStore(database),
                new com.bb_docs.hermitix.orbit.data.ProjectStore(database)).register(router);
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
        db.execute("delete from sys_project");
        db.execute("delete from sys_system");
    }

    // ── 内置系统：创建 ──────────────────────────────────────────────────

    @Test
    void createSystemDerivesCodeFromNameWhenOmitted() {
        Map<String, Object> result = data(call("POST", "/api/v1/systems",
                adminCtx(Map.of("name", "My System"))));
        assertEquals("my-system", result.get("code"), "不给 code → 由名称 slug 化");
    }

    @Test
    void createSystemFallsBackWhenNameYieldsNoUsableCode() {
        // 纯中文名 slug 化后为空 → 回落 sys<时间戳>，而不是让创建失败
        Map<String, Object> result = data(call("POST", "/api/v1/systems",
                adminCtx(Map.of("name", "中文系统"))));
        assertTrue(((String) result.get("code")).startsWith("sys"), "空 slug → sys 前缀兜底：" + result);
    }

    @Test
    void createSystemRejectsDuplicateCode() {
        system(1, "R3", "r3");
        assertEquals(1005, codeThrown(() -> call("POST", "/api/v1/systems",
                adminCtx(Map.of("name", "另一个", "code", "r3")))), "标识已被占用 → 1005");
    }

    // ── 内置系统：修改 / 删除 ───────────────────────────────────────────

    @Test
    void updateSystemRejectsNonOwner() {
        system(1, "R3", "r3", 999L);   // owner 是别人
        assertEquals(1003, codeThrown(() -> call("PUT", "/api/v1/systems/r3",
                memberCtx(Map.of("name", "改名")))), "非创建者且非管理员 → 1003");
    }

    @Test
    void updateSystemRejectsEmptyName() {
        system(1, "R3", "r3");
        assertEquals(1001, codeThrown(() -> call("PUT", "/api/v1/systems/r3",
                adminCtx(Map.of("code", "r3-new")))), "名称必填 → 1001");
    }

    @Test
    void updateSystemRejectsInvalidNewCode() {
        system(1, "R3", "r3");
        assertEquals(1001, codeThrown(() -> call("PUT", "/api/v1/systems/r3",
                adminCtx(Map.of("name", "R3", "code", "带 空格")))), "标识格式非法 → 1001");
    }

    @Test
    void updateSystemRejectsDuplicateNewCode() {
        system(1, "R3", "r3");
        system(2, "E2E", "e2e");
        assertEquals(1005, codeThrown(() -> call("PUT", "/api/v1/systems/r3",
                adminCtx(Map.of("name", "R3", "code", "e2e")))), "改成别人已用的标识 → 1005");
    }

    @Test
    void updateSystemKeepsCodeAndAppliesName() {
        system(1, "R3", "r3");
        Map<String, Object> result = data(call("PUT", "/api/v1/systems/r3",
                adminCtx(Map.of("name", "R3 新版"))));
        assertEquals("r3", result.get("code"), "不传 code → 保持原标识");
        assertEquals("R3 新版", db.one("select name from sys_system where id = 1", List.of()).get("name"));
    }

    @Test
    void deleteSystemRejectsWhenProjectsRemain() {
        system(1, "R3", "r3");
        project(10, 1, "alpha", "alpha");
        assertEquals(1006, codeThrown(() -> call("DELETE", "/api/v1/systems/r3", adminCtx(Map.of()))),
                "系统下还有项目 → 1006（先删项目）");
    }

    @Test
    void deleteSystemSoftDeletesWhenEmpty() {
        system(1, "R3", "r3");
        assertEquals(Boolean.TRUE, data(call("DELETE", "/api/v1/systems/r3", adminCtx(Map.of()))).get("deleted"));
        // 软删：行还在，is_deleted=1（byCode 查不到即不可见）
        assertEquals(1, ((Number) db.one("select is_deleted from sys_system where id = 1", List.of())
                .get("is_deleted")).intValue());
    }

    // ── 内置系统：列表 ──────────────────────────────────────────────────

    @Test
    void listSystemsIncludesProjectCount() {
        system(1, "R3", "r3");
        project(10, 1, "alpha", "alpha");

        List<Map<String, Object>> list = rows(call("GET", "/api/v1/systems", adminCtx(Map.of()), Map.of()));
        assertEquals(1, list.size());
        assertEquals(1, ((Number) list.get(0).get("projectCount")).intValue(), "带项目数（删除前能看清）");
    }

    // ── 项目：创建 ──────────────────────────────────────────────────────

    @Test
    void createProjectDerivesSlugAndMakesCreatorMaintainer() {
        system(1, "R3", "r3");
        Map<String, Object> result = data(call("POST", "/api/v1/projects",
                adminCtx(Map.of("name", "Alpha Project", "systemId", 1))));
        assertEquals("alpha-project", result.get("slug"), "不给 slug → 由名称 slug 化");

        Map<String, Object> member = db.one(
                "select project_role as role from sys_project_member where user_id = ?", List.of(ADMIN));
        assertEquals("MAINTAINER", member.get("role"), "创建者自动成为 MAINTAINER");
    }

    @Test
    void createProjectFallsBackWhenNameYieldsNoUsableSlug() {
        system(1, "R3", "r3");
        Map<String, Object> result = data(call("POST", "/api/v1/projects",
                adminCtx(Map.of("name", "中文项目", "systemId", 1))));
        assertTrue(((String) result.get("slug")).startsWith("p"), "空 slug → p 前缀兜底：" + result);
    }

    @Test
    void createProjectRejectsUnknownSystemId() {
        assertEquals(1004, codeThrown(() -> call("POST", "/api/v1/projects",
                adminCtx(Map.of("name", "X", "systemId", 999)))), "所属系统不存在 → 1004");
    }

    @Test
    void createProjectRequiresASystem() {
        system(1, "R3", "r3");
        assertEquals(1001, codeThrown(() -> call("POST", "/api/v1/projects",
                adminCtx(Map.of("name", "X")))), "既无 systemId 也无 systemCode → 1001");
    }

    @Test
    void createProjectResolvesSystemByCodeAsFallback() {
        system(1, "R3", "r3");
        Map<String, Object> result = data(call("POST", "/api/v1/projects",
                adminCtx(Map.of("name", "X", "systemCode", "r3"))));
        assertTrue(result.get("id") instanceof Number, "按 systemCode 也能定位系统（不必先查 id）");
    }

    @Test
    void createProjectRejectsInvalidSlug() {
        system(1, "R3", "r3");
        assertEquals(1001, codeThrown(() -> call("POST", "/api/v1/projects",
                adminCtx(Map.of("name", "X", "systemId", 1, "slug", "带 空格")))), "标识格式非法 → 1001");
    }

    @Test
    void createProjectDefaultsVisibilityToPrivate() {
        system(1, "R3", "r3");
        data(call("POST", "/api/v1/projects", adminCtx(Map.of("name", "X", "systemId", 1))));
        assertEquals("PRIVATE", db.one("select visibility from sys_project", List.of()).get("visibility"),
                "默认「成员可见」，避免新项目默认全平台可见");
    }

    @Test
    void createProjectRejectsUnknownVisibility() {
        system(1, "R3", "r3");
        assertEquals(1001, codeThrown(() -> call("POST", "/api/v1/projects",
                adminCtx(Map.of("name", "X", "systemId", 1, "visibility", "SECRET")))),
                "可见性只能是 PUBLIC / PRIVATE → 1001");
    }

    // ── 项目：列表（按系统过滤） ────────────────────────────────────────

    @Test
    void listProjectsFiltersBySystemId() {
        system(1, "R3", "r3");
        system(2, "E2E", "e2e");
        project(10, 1, "alpha", "alpha");
        project(20, 2, "bravo", "bravo");

        assertEquals(2, listSize(call("GET", "/api/v1/projects", adminCtx(Map.of()), Map.of())),
                "不传 systemId → 全部");
        List<Map<String, Object>> filtered = rows(call("GET", "/api/v1/projects",
                adminCtx(Map.of(), Map.of("systemId", "2")), Map.of()));
        assertEquals(1, filtered.size(), "只看系统 2");
        assertEquals("bravo", filtered.get(0).get("name"));
    }

    // ── 项目：修改 ──────────────────────────────────────────────────────

    @Test
    void updateProjectRejectsInvalidSlug() {
        assertEquals(1001, codeThrown(() -> call("PUT", "/api/v1/projects/alpha",
                projectCtx(Map.of("name", "Alpha", "slug", "带 空格")))), "标识格式非法 → 1001");
    }

    @Test
    void updateProjectRejectsDuplicateSlug() {
        system(1, "R3", "r3");
        project(10, 1, "alpha", "alpha");
        project(20, 1, "bravo", "bravo");
        ScriptContext ctx = projectCtx(Map.of("name", "Alpha", "slug", "bravo"));
        ctx.project.put("id", 10L);
        assertEquals(1005, codeThrown(() -> call("PUT", "/api/v1/projects/alpha", ctx)),
                "改成别人已用的标识 → 1005");
    }

    @Test
    void updateProjectKeepsVisibilityWhenOmitted() {
        system(1, "R3", "r3");
        project(10, 1, "alpha", "alpha");
        ScriptContext ctx = projectCtx(Map.of("name", "Alpha 新版"));
        ctx.project.put("id", 10L);
        data(call("PUT", "/api/v1/projects/alpha", ctx));
        assertEquals("PUBLIC", db.one("select visibility from sys_project where id = 10", List.of())
                .get("visibility"), "省略 visibility → 保持原值（不悄悄改成别的）");
    }

    @Test
    void updateProjectRejectsUnknownVisibility() {
        system(1, "R3", "r3");
        project(10, 1, "alpha", "alpha");
        ScriptContext ctx = projectCtx(Map.of("name", "Alpha", "visibility", "SECRET"));
        ctx.project.put("id", 10L);
        assertEquals(1001, codeThrown(() -> call("PUT", "/api/v1/projects/alpha", ctx)));
    }

    @Test
    void updateProjectRequiresManageRole() {
        system(1, "R3", "r3");
        project(10, 1, "alpha", "alpha");
        ScriptContext ctx = memberCtx(Map.of("name", "Alpha"));
        ctx.project = new LinkedHashMap<>(Map.of("id", 10L, "slug", "alpha", "visibility", "PUBLIC",
                "role", "VIEWER"));
        assertEquals(1003, codeThrown(() -> call("PUT", "/api/v1/projects/alpha", ctx)),
                "非管理员 + 项目角色非 MAINTAINER → 1003");
    }

    // ── 项目：删除 ──────────────────────────────────────────────────────

    @Test
    void deleteProjectSoftDeletesAndDropsMembers() {
        system(1, "R3", "r3");
        project(10, 1, "alpha", "alpha");
        db.execute("insert into sys_project_member (project_id, user_id, project_role, create_time)"
                + " values (10, 1, 'MAINTAINER', '2026-01-01 00:00:00')", List.of());
        ScriptContext ctx = adminCtx(Map.of());
        ctx.project = new LinkedHashMap<>(Map.of("id", 10L, "slug", "alpha", "visibility", "PUBLIC"));

        assertEquals(Boolean.TRUE, data(call("DELETE", "/api/v1/projects/alpha", ctx)).get("deleted"));
        assertEquals(1, ((Number) db.one("select is_deleted from sys_project where id = 10", List.of())
                .get("is_deleted")).intValue(), "软删项目");
        assertEquals(0, db.count("select count(*) from sys_project_member where project_id = 10", List.of()),
                "成员行一并清掉");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void system(long id, String name, String code) {
        system(id, name, code, ADMIN);
    }

    private static void system(long id, String name, String code, long ownerId) {
        db.execute("insert into sys_system (id, name, code, status, owner_id, is_deleted)"
                + " values (?, ?, ?, 'ACTIVE', ?, 0)", List.of(id, name, code, ownerId));
    }

    private static void project(long id, long systemId, String name, String slug) {
        db.execute("insert into sys_project (id, system_id, name, slug, visibility, status, is_deleted)"
                + " values (?, ?, ?, ?, 'PUBLIC', 'ACTIVE', 0)", List.of(id, systemId, name, slug));
    }

    private static ScriptContext adminCtx(Map<String, Object> body) {
        return adminCtx(body, Map.of());
    }

    private static ScriptContext adminCtx(Map<String, Object> body, Map<String, String> params) {
        ScriptContext ctx = base(body, params);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", ADMIN);
        user.put("username", "admin");
        user.put("roles", List.of("ADMIN"));
        ctx.user = user;
        return ctx;
    }

    /** 已登录但非管理员。 */
    private static ScriptContext memberCtx(Map<String, Object> body) {
        ScriptContext ctx = base(body, Map.of());
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", 2L);
        user.put("username", "bob");
        user.put("roles", List.of("USER"));
        ctx.user = user;
        return ctx;
    }

    /** 管理员 + 一个可改的项目上下文（id 由用例按需覆盖）。 */
    private static ScriptContext projectCtx(Map<String, Object> body) {
        ScriptContext ctx = adminCtx(body);
        ctx.project = new LinkedHashMap<>(Map.of("id", 10L, "slug", "alpha", "visibility", "PUBLIC"));
        return ctx;
    }

    private static ScriptContext base(Map<String, Object> body, Map<String, String> params) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.body.putAll(body);
        request.params.putAll(params);
        ctx.request = request;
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

    private static int codeThrown(org.junit.jupiter.api.function.Executable action) {
        return assertThrows(ApiException.class, action).getCode();
    }

    private static int listSize(Object raw) {
        return rows(raw).size();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    /** 分页端点的 `data.list`。 */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        Map<String, Object> envelope = (Map<String, Object>) raw;
        if (envelope.get("data") instanceof Map) {
            return (List<Map<String, Object>>) ((Map<String, Object>) envelope.get("data")).get("list");
        }
        return (List<Map<String, Object>>) envelope.get("data");
    }
}
