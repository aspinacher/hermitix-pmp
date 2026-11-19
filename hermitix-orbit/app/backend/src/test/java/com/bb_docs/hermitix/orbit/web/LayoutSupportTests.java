package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LayoutStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 布局方案**权限判定与取参**（{@link LayoutSupport}）的用例：真 SQLite + 真 kernel SQL 目录。
 *
 * <p>这一族是安全边界（谁能读 / 写哪个方案），逐分支钉住——身份助手（{@code isAdmin} /
 * {@code userId} / {@code rolesOf} / {@code ownerOf}）、项目维护者判定（{@code project:}
 * 归属 + 成员角色）、取参（{@code ctx.project} 或 {@code ?project=slug} 两条来路），以及四档
 * 读写判定的放行与拒绝。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class LayoutSupportTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("layout-support-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("layout.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));

        // 项目 1 连 slug alpha；用户 7 是项目 1 的维护者、项目 3 的参与者、项目 5 的参与者
        db.execute("insert into sys_project (id, system_id, name, slug) values (1, 1, 'Alpha', 'alpha')");
        db.execute("insert into sys_project_member (project_id, user_id, project_role) values (1, 7, 'MAINTAINER')");
        db.execute("insert into sys_project_member (project_id, user_id, project_role) values (3, 7, 'CONTRIBUTOR')");
        db.execute("insert into sys_project_member (project_id, user_id, project_role) values (5, 7, 'CONTRIBUTOR')");
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    // ── 身份助手 ────────────────────────────────────────────────────────

    @Test
    void identityHelpersReadUserMap() {
        assertTrue(LayoutSupport.isAdmin(user(7L, "ADMIN")));
        assertFalse(LayoutSupport.isAdmin(user(7L, "TESTER")), "非 ADMIN 角色不算管理员");
        assertFalse(LayoutSupport.isAdmin(base()), "无用户不是管理员");

        assertEquals(7L, LayoutSupport.userId(user(7L, "TESTER")));
        assertNull(LayoutSupport.userId(user("7", "TESTER")), "userId 不是数字 → null");
        assertNull(LayoutSupport.userId(base()), "无用户 → null");

        assertEquals(List.of("ADMIN", "TESTER"), LayoutSupport.rolesOf(user(1L, "ADMIN", "TESTER")));
        assertEquals(List.of(), LayoutSupport.rolesOf(base()), "无用户 → 空名单");
    }

    @Test
    void rolesNotAListIsTreatedAsAbsent() {
        ScriptContext ctx = base();
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("roles", "ADMIN");   // 形状不对：冒充列表的字符串
        ctx.user = u;
        assertFalse(LayoutSupport.isAdmin(ctx));
        assertEquals(List.of(), LayoutSupport.rolesOf(ctx));
    }

    @Test
    void ownerOfReadsOwnerOrNull() {
        assertNull(LayoutSupport.ownerOf(new LinkedHashMap<>()));
        Map<String, Object> scheme = new LinkedHashMap<>();
        scheme.put("owner", "project:1");
        assertEquals("project:1", LayoutSupport.ownerOf(scheme));
    }

    // ── 项目维护者判定 ──────────────────────────────────────────────────

    @Test
    void isProjectMaintainerGuardsShapeThenQueriesMembership() {
        assertFalse(LayoutSupport.isProjectMaintainer(user(7L), db, null), "无归属 → false");
        assertFalse(LayoutSupport.isProjectMaintainer(user(7L), db, "role:ADMIN"), "非 project: 前缀 → false");
        assertFalse(LayoutSupport.isProjectMaintainer(user(7L), db, "project:abc"), "编号非数 → false");
        assertFalse(LayoutSupport.isProjectMaintainer(base(), db, "project:1"), "无用户 → false");
        assertFalse(LayoutSupport.isProjectMaintainer(user("7", "X"), db, "project:1"), "userId 非数 → false");
        assertFalse(LayoutSupport.isProjectMaintainer(user(7L), db, "project:2"), "非成员 → false（无成员行）");
        assertFalse(LayoutSupport.isProjectMaintainer(user(7L), db, "project:3"), "参与者不是维护者 → false");

        assertTrue(LayoutSupport.isProjectMaintainer(user(7L), db, "project:1"), "维护者 → true");
    }

    // ── 取参：项目 id 的两条来路 ───────────────────────────────────────

    @Test
    void projectIdFromContextProjectOrSlugParam() {
        assertEquals(1L, LayoutSupport.projectId(withProject(1L), db), "上下文项目直接取 id");

        // 上下文项目 id 不是数字 → 回落查询参数；没带参数 → null
        assertEquals(null, LayoutSupport.projectId(withProject("x"), db));
        assertEquals(null, LayoutSupport.projectId(base(), db), "既无上下文项目也无 ?project= → null");
        assertEquals(null, LayoutSupport.projectId(param(base(), ""), db), "空 slug 视为没带");

        assertEquals(1L, LayoutSupport.projectId(param(base(), "alpha"), db), "?project=alpha → 项目 1");
        assertNull(LayoutSupport.projectId(param(base(), "nope"), db), "未知 slug → null");
    }

    // ── 项目角色（回落口径）────────────────────────────────────────────

    @Test
    void projectRoleOfReadsMembershipAndFallsBackToMaintainerForAdmin() {
        assertNull(LayoutSupport.projectRoleOf(base(), db), "取不到项目 → null");

        assertEquals("CONTRIBUTOR", LayoutSupport.projectRoleOf(withProject(5L, "TESTER"), db),
                "成员身份存在 → 取库里的项目角色");
        assertEquals("MAINTAINER", LayoutSupport.projectRoleOf(withProject(1L, "TESTER"), db));

        assertEquals("MAINTAINER", LayoutSupport.projectRoleOf(withProject(2L, "ADMIN"), db),
                "无成员行 + 管理员 → 回落维护者");
        assertNull(LayoutSupport.projectRoleOf(withProject(2L), db), "无成员行 + 非管理员 → null");
        assertEquals("MAINTAINER", LayoutSupport.projectRoleOf(withProject(2L, true), db),
                "userId 非数跳过成员查询 + 管理员 → 回落维护者");
    }

    // ── requireReadable ─────────────────────────────────────────────────

    @Test
    void requireReadableAllowsAdminOwnerAndProjectMaintainer() {
        assertDoesNotThrow(() -> LayoutSupport.requireReadable(user(7L, "ADMIN"), db, scheme("ROLE", "x")),
                "管理员一律可读");

        assertDoesNotThrow(() -> LayoutSupport.requireReadable(user(7L), db, scheme(LayoutStore.SCOPE_USER, "user:7")),
                "个人档归属本人可读");
        assertThrows(ApiException.class, () -> LayoutSupport.requireReadable(
                user(7L), db, scheme(LayoutStore.SCOPE_USER, "user:9")), "个人档非本人不可读");
        assertThrows(ApiException.class, () -> LayoutSupport.requireReadable(
                user(7L), db, scheme(LayoutStore.SCOPE_USER, null)), "个人档无归属不可读");

        assertDoesNotThrow(() -> LayoutSupport.requireReadable(
                user(7L), db, scheme(LayoutStore.SCOPE_PROJECT, "project:1")), "项目档维护者可读");
        assertThrows(ApiException.class, () -> LayoutSupport.requireReadable(
                user(7L), db, scheme(LayoutStore.SCOPE_PROJECT, "project:2")), "项目档非维护者不可读");

        assertThrows(ApiException.class, () -> LayoutSupport.requireReadable(
                user(7L), db, scheme(LayoutStore.SCOPE_ROLE, "role:TESTER")), "角色档非管理员不可读");
    }

    // ── requireWritable ─────────────────────────────────────────────────

    @Test
    void requireWritableGuardsByScope() {
        // 平台档 / 角色档：仅管理员
        assertDoesNotThrow(() -> LayoutSupport.requireWritable(user(7L, "ADMIN"), db, LayoutStore.SCOPE_PLATFORM, null));
        assertDoesNotThrow(() -> LayoutSupport.requireWritable(user(7L, "ADMIN"), db, LayoutStore.SCOPE_ROLE, "role:x"));
        assertThrows(ApiException.class, () -> LayoutSupport.requireWritable(
                user(7L), db, LayoutStore.SCOPE_PLATFORM, null), "平台档非管理员不可写");
        assertThrows(ApiException.class, () -> LayoutSupport.requireWritable(
                user(7L), db, LayoutStore.SCOPE_ROLE, "role:x"), "角色档非管理员不可写");

        // 项目档：管理员或该项目维护者
        assertDoesNotThrow(() -> LayoutSupport.requireWritable(
                user(7L, "ADMIN"), db, LayoutStore.SCOPE_PROJECT, "project:2"), "项目档管理员可写");
        assertDoesNotThrow(() -> LayoutSupport.requireWritable(
                user(7L), db, LayoutStore.SCOPE_PROJECT, "project:1"), "项目档维护者可写");
        assertThrows(ApiException.class, () -> LayoutSupport.requireWritable(
                user(7L), db, LayoutStore.SCOPE_PROJECT, "project:2"), "项目档非维护者不可写");

        // 其它档（个人）：仅本人
        assertDoesNotThrow(() -> LayoutSupport.requireWritable(
                user(7L), db, LayoutStore.SCOPE_USER, "user:7"), "个人档本人可写");
        assertThrows(ApiException.class, () -> LayoutSupport.requireWritable(
                user(7L), db, LayoutStore.SCOPE_USER, "user:9"), "个人档非本人不可写");
        assertThrows(ApiException.class, () -> LayoutSupport.requireWritable(
                user(7L), db, LayoutStore.SCOPE_USER, null), "个人档无归属不可写");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static ScriptContext base() {
        ScriptContext ctx = new ScriptContext(db);
        ctx.request = new ServerRequest();
        return ctx;
    }

    private static ScriptContext user(Long userId, String... roles) {
        ScriptContext ctx = base();
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("userId", userId);
        u.put("roles", List.of(roles));
        ctx.user = u;
        return ctx;
    }

    /** 无用户的「怪 userId」上下文：userId 是字符串，用来打「非数字」分支。 */
    private static ScriptContext user(String userId, String role) {
        ScriptContext ctx = base();
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("userId", userId);
        u.put("roles", List.of(role));
        ctx.user = u;
        return ctx;
    }

    /** 上下文里带项目；projectId 可为数字或非数字。 */
    private static ScriptContext withProject(Object projectId, String... roles) {
        ScriptContext ctx = base();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", projectId);
        ctx.project = p;
        if (roles.length > 0) {
            Map<String, Object> u = new LinkedHashMap<>();
            u.put("userId", 7L);
            u.put("roles", List.of(roles));
            ctx.user = u;
        }
        return ctx;
    }

    /** 同上，但 userId 用字符串（打「非数字 userId」分支）。 */
    private static ScriptContext withProject(Object projectId, boolean stringUserId) {
        ScriptContext ctx = withProject(projectId);
        if (stringUserId) {
            Map<String, Object> u = new LinkedHashMap<>();
            u.put("userId", "7");
            u.put("roles", List.of("ADMIN"));
            ctx.user = u;
        }
        return ctx;
    }

    /** 带 ?project= 查询参数的无项目上下文。 */
    private static ScriptContext param(ScriptContext ctx, String slug) {
        ctx.request.params.put("project", slug);
        return ctx;
    }

    private static Map<String, Object> scheme(String scope, String owner) {
        Map<String, Object> scheme = new LinkedHashMap<>();
        scheme.put("scope", scope);
        scheme.put("owner", owner);
        return scheme;
    }
}
