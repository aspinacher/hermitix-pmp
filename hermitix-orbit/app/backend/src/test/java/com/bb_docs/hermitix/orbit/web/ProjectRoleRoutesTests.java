package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.ProjectMemberStore;
import com.bb_docs.hermitix.orbit.data.ProjectRoleAdminStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.plugin.PluginLoader;
import com.bb_docs.hermitix.orbit.plugin.PluginManifest;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ProjectRoleRoutes} 的**路由层契约**（L2）：真 {@link Router} + 真 SQLite + 真 SQL 目录
 * + **真 `defect/module.json`**（权限点的作用域由真清单推导，不是造出来的）。
 *
 * <p>钉住两道**安全问题**与一条**读侧回落**：</p>
 * <ol>
 *   <li><b>增删改与授权要平台管理员</b>（1003）——项目角色能挂权限点，若登录即可改，就是提权；</li>
 *   <li><b>授权只收项目级权限点</b>——平台级权限点（作用域 PLATFORM）上不了项目角色，否则同样提权；
 *       清单里的 `defect:view` 是 PROJECT（收），而**认不出的码按 PLATFORM 处理**（拒）——宁可授不了，
 *       也不因拼错码把平台权限下放；</li>
 *   <li><b>`my-permissions` 读侧回落</b>（S-54 / 上游 P-47）：表里没给该角色存过权限时，回落清单
 *       `roleGrants` 推导的内置授权——老库（DDL 不种内置授权）立即生效；表里有行则以表为准。</li>
 * </ol>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ProjectRoleRoutesTests {

    /** 项目级权限点（清单未声明 scope 且非 `system:` 前缀 → PROJECT）。 */
    private static final String PROJECT_SCOPED = "defect:view";
    /** 造出来的平台级权限点（清单里没有 → 认不出 → 按 PLATFORM 处理 → 拒）。 */
    private static final String PLATFORM_SCOPED = "system:user:manage";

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
        Path root = TestTemp.dir("project-role-routes-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("roles.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));

        PluginRegistry registry = new PluginRegistry(new SystemConfigStore(database),
                new MenuConfigStore(database), true);
        PluginManifest manifest = new ObjectMapper().readValue(
                Path.of("app/modules/delivery/module.json").toFile(), PluginManifest.class);
        PluginLoader.LoadedPlugin loaded = new PluginLoader.LoadedPlugin();
        loaded.manifest = manifest;
        registry.register(loaded);

        router = new Router();
        new ProjectRoleRoutes(registry, new ProjectRoleAdminStore(database),
                new ProjectMemberStore(database)).register(router);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from sys_project_role_permission");
        db.execute("delete from sys_project_member");
        db.execute("delete from sys_project_role where builtin = 0");
    }

    // ── 列表 ────────────────────────────────────────────────────────────

    @Test
    void listCarriesPermissionsAndMemberCount() {
        db.execute("insert into sys_project_role_permission (role_code, permission_code)"
                + " values ('MAINTAINER', ?)", List.of(PROJECT_SCOPED));
        db.execute("insert into sys_project_member (project_id, user_id, project_role, create_time)"
                + " values (1, 9, 'MAINTAINER', '2026-01-01 00:00:00')", List.of());

        Map<String, Object> builtin = rowByCode(rows(call("GET", "/api/v1/project-roles", adminCtx())),
                "MAINTAINER");
        assertEquals(List.of(PROJECT_SCOPED), builtin.get("permissionCodes"), "带上该角色的权限点");
        assertEquals(1, ((Number) builtin.get("memberCount")).intValue(), "带上引用它的成员数（删前看得见）");
        assertTrue((Boolean) builtin.get("builtin"), "内置角色标 builtin=true");

        Map<String, Object> viewer = rowByCode(rows(call("GET", "/api/v1/project-roles", adminCtx())), "VIEWER");
        assertEquals(List.of(), viewer.get("permissionCodes"), "没存过权限的角色回空清单（不是 null）");
        assertEquals(0, ((Number) viewer.get("memberCount")).intValue());
        assertTrue((Boolean) viewer.get("builtin"), "VIEWER 也是内置角色（schema 种子）");
    }

    // ── 增删改：权限门 ──────────────────────────────────────────────────

    @Test
    void writeRequiresPlatformAdmin() {
        assertEquals(1003, codeThrown(() -> call("POST", "/api/v1/project-roles",
                memberCtx(Map.of("code", "QA", "name", "测试")))), "登录即可改项目角色 = 提权 → 1003");
        assertEquals(1003, codeThrown(() -> call("PUT", "/api/v1/project-roles/1",
                memberCtx(Map.of("name", "x")))));
        assertEquals(1003, codeThrown(() -> call("DELETE", "/api/v1/project-roles/1", memberCtx(Map.of()))));
        assertEquals(1003, codeThrown(() -> call("POST", "/api/v1/project-roles/1/permissions",
                memberCtx(Map.of("permissionCodes", List.of(PROJECT_SCOPED))))));
    }

    // ── 创建 ────────────────────────────────────────────────────────────

    @Test
    void createValidatesCodeAndName() {
        assertEquals(1001, codeThrown(() -> call("POST", "/api/v1/project-roles",
                adminCtx(Map.of("code", "qa_lower", "name", "小写开头")))), "编码须大写字母开头 → 1001");
        assertEquals(1001, codeThrown(() -> call("POST", "/api/v1/project-roles",
                adminCtx(Map.of("code", "QA")))), "缺名称 → 1001");
    }

    @Test
    void createRejectsDuplicateCode() {
        assertEquals(1005, codeThrown(() -> call("POST", "/api/v1/project-roles",
                adminCtx(Map.of("code", "MAINTAINER", "name", "重复")))), "编码已存在 → 1005");
    }

    @Test
    void createInsertsCustomRole() {
        Map<String, Object> result = data(call("POST", "/api/v1/project-roles",
                adminCtx(Map.of("code", "QA_LEAD", "name", "测试负责人", "description", "管测试"))));
        assertEquals("QA_LEAD", result.get("code"));
        assertEquals(0, ((Number) db.one("select builtin from sys_project_role where code = 'QA_LEAD'",
                List.of()).get("builtin")).intValue(), "新建的是自定义角色（builtin=0）");
    }

    // ── 修改 ────────────────────────────────────────────────────────────

    @Test
    void updateRejectsEmptyName() {
        long id = customRole("QA", "测试");
        assertEquals(1001, codeThrown(() -> call("PUT", "/api/v1/project-roles/" + id,
                adminCtx(Map.of("name", "   ")))), "名称为空 → 1001");
    }

    @Test
    void updateRejectsMissingRole() {
        assertEquals(1004, codeThrown(() -> call("PUT", "/api/v1/project-roles/999999",
                adminCtx(Map.of("name", "x")))));
    }

    @Test
    void updateAppliesNameAndDescription() {
        long id = customRole("QA", "测试");
        assertEquals(Boolean.TRUE, data(call("PUT", "/api/v1/project-roles/" + id,
                adminCtx(Map.of("name", "质量保证", "description", "改过了")))).get("updated"));
        Map<String, Object> row = db.one("select name, description from sys_project_role where id = ?",
                List.of(id));
        assertEquals("质量保证", row.get("name"));
        assertEquals("改过了", row.get("description"));
    }

    // ── 删除 ────────────────────────────────────────────────────────────

    @Test
    void removeRejectsBuiltinAndInUseAndMissing() {
        long builtinId = ((Number) db.one("select id from sys_project_role where code = 'VIEWER'",
                List.of()).get("id")).longValue();
        assertEquals(1006, codeThrown(() -> call("DELETE", "/api/v1/project-roles/" + builtinId,
                adminCtx())), "内置角色不能删 → 1006");

        long id = customRole("QA", "测试");
        db.execute("insert into sys_project_member (project_id, user_id, project_role, create_time)"
                + " values (1, 9, 'QA', '2026-01-01 00:00:00')", List.of());
        assertEquals(1005, codeThrown(() -> call("DELETE", "/api/v1/project-roles/" + id,
                adminCtx())), "还有成员在用 → 1005（先改派）");

        assertEquals(1004, codeThrown(() -> call("DELETE", "/api/v1/project-roles/999999", adminCtx())));
    }

    @Test
    void removeDeletesRoleAndItsPermissions() {
        long id = customRole("QA", "测试");
        db.execute("insert into sys_project_role_permission (role_code, permission_code)"
                + " values ('QA', ?)", List.of(PROJECT_SCOPED));

        assertEquals(Boolean.TRUE, data(call("DELETE", "/api/v1/project-roles/" + id, adminCtx()))
                .get("deleted"));
        assertEquals(0, db.count("select count(*) from sys_project_role where code = 'QA'", List.of()));
        assertEquals(0, db.count("select count(*) from sys_project_role_permission where role_code = 'QA'",
                List.of()), "权限行一并清掉（不留孤儿）");
    }

    // ── 授权 ────────────────────────────────────────────────────────────

    @Test
    void assignKeepsOnlyProjectScopedUniqueCodes() {
        long id = customRole("QA", "测试");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("permissionCodes", new ArrayList<>(java.util.Arrays.asList(
                PROJECT_SCOPED, PROJECT_SCOPED,          // 重复 → 去重
                PLATFORM_SCOPED,                         // 平台级 → 拒（否则提权）
                null,                                    // 空项 → 跳过
                "   ")));                                // 空白 → 跳过

        List<?> kept = (List<?>) data(call("POST", "/api/v1/project-roles/" + id + "/permissions",
                adminCtx(body))).get("permissionCodes");
        assertEquals(List.of(PROJECT_SCOPED), kept, "只留项目级且去重：" + kept);
    }

    @Test
    void assignReplacesExistingGrants() {
        long id = customRole("QA", "测试");
        db.execute("insert into sys_project_role_permission (role_code, permission_code)"
                + " values ('QA', 'defect:view:project')", List.of());

        data(call("POST", "/api/v1/project-roles/" + id + "/permissions",
                adminCtx(Map.of("permissionCodes", List.of(PROJECT_SCOPED)))));

        assertEquals(1, db.count("select count(*) from sys_project_role_permission where role_code = 'QA'",
                List.of()), "全量替换，不是追加");
        assertEquals(PROJECT_SCOPED, db.one(
                "select permission_code as code from sys_project_role_permission where role_code = 'QA'",
                List.of()).get("code"));
    }

    @Test
    void resetPermissionsClearsTable() {
        long id = customRole("QA", "测试");
        db.execute("insert into sys_project_role_permission (role_code, permission_code)"
                + " values ('QA', ?)", List.of(PROJECT_SCOPED));

        assertEquals(Boolean.TRUE, data(call("DELETE", "/api/v1/project-roles/" + id + "/permissions",
                adminCtx())).get("reset"));
        assertEquals(0, db.count("select count(*) from sys_project_role_permission where role_code = 'QA'",
                List.of()), "清空即回落清单默认（S-54）");
    }

    @Test
    void resetPermissionsRejectsMissingRole() {
        assertEquals(1004, codeThrown(() -> call("DELETE", "/api/v1/project-roles/999999/permissions",
                adminCtx())));
    }

    // ── 我在本项目的有效权限 ────────────────────────────────────────────

    @Test
    void myPermissionsRequiresLogin() {
        assertEquals(1002, codeThrown(() -> call("GET", "/api/v1/projects/alpha/my-permissions",
                anonCtx("VIEWER"))), "匿名 → 1002");
    }

    @Test
    void myPermissionsPrefersTheTable() {
        db.execute("insert into sys_project_role_permission (role_code, permission_code)"
                + " values ('VIEWER', ?)", List.of(PROJECT_SCOPED));
        db.execute("insert into sys_project_role_permission (role_code, permission_code)"
                + " values ('VIEWER', ?)", List.of(PLATFORM_SCOPED));

        Map<String, Object> result = data(call("GET", "/api/v1/projects/alpha/my-permissions",
                adminCtx("VIEWER")));
        assertEquals("VIEWER", result.get("role"));
        assertEquals(List.of(PROJECT_SCOPED), result.get("permissions"),
                "表里有行即以表为准，且滤掉平台级：" + result);
    }

    @Test
    void myPermissionsFallsBackToManifestGrants() {
        // 表空（DDL 不种内置授权）→ 回落 defect 清单里 VIEWER 的授权（都带 defect: 前缀 → PROJECT）
        Map<String, Object> result = data(call("GET", "/api/v1/projects/alpha/my-permissions",
                adminCtx("VIEWER")));
        assertFalse(((List<?>) result.get("permissions")).isEmpty(),
                "回落清单 roleGrants，老库立即生效（S-54）：" + result);
        assertTrue(((List<?>) result.get("permissions")).contains("defect:view"));
    }

    @Test
    void myPermissionsGuestRoleHasNone() {
        Map<String, Object> result = data(call("GET", "/api/v1/projects/alpha/my-permissions",
                adminCtx("GUEST")));
        assertEquals(List.of(), result.get("permissions"), "访客角色不带额外权限");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long customRole(String code, String name) {
        return db.insert("insert into sys_project_role (code, name, builtin) values (?, ?, 0)",
                List.of(code, name));
    }

    private static Map<String, Object> rowByCode(List<Map<String, Object>> rows, String code) {
        for (Map<String, Object> row : rows) {
            if (code.equals(row.get("code"))) {
                return row;
            }
        }
        throw new AssertionError("没有角色 " + code + "：" + rows);
    }

    private static ScriptContext adminCtx() {
        return adminCtx(Map.of());
    }

    private static ScriptContext adminCtx(Map<String, Object> body) {
        return ctx(body, List.of("ADMIN"), Map.of("id", 1L, "slug", "alpha"));
    }

    /** 已登录 + 指定项目角色。 */
    private static ScriptContext adminCtx(String projectRole) {
        return ctx(Map.of(), List.of("ADMIN"), Map.of("id", 1L, "slug", "alpha", "role", projectRole));
    }

    private static ScriptContext memberCtx(Map<String, Object> body) {
        return ctx(body, List.of("USER"), Map.of("id", 1L, "slug", "alpha"));
    }

    private static ScriptContext anonCtx(String projectRole) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        ctx.request = request;
        ctx.project = new LinkedHashMap<>(Map.of("id", 1L, "slug", "alpha", "role", projectRole));
        return ctx;
    }

    private static ScriptContext ctx(Map<String, Object> body, List<String> roles, Map<String, Object> project) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.body.putAll(body);
        ctx.request = request;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", ADMIN);
        user.put("username", "admin");
        user.put("roles", roles);
        ctx.user = user;
        ctx.project = new LinkedHashMap<>(project);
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    /** 列表端点（角色清单是裸数组）。 */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) ((Map<String, Object>) raw).get("data");
    }
}
