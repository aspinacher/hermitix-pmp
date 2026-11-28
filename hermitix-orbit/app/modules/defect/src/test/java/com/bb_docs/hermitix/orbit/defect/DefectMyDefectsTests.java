package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 指派给我的缺陷 {@link MyDefects}（`GET /api/v1/me/defects`）：
 * 真 SQLite（内核 `sys_project` / `sys_project_member` + 插件 `defect`）+ 真 SQL 目录，直调 handler。
 *
 * <p>钉三件事：跨项目按**用户名**（`d.assignee = username`）取我名下的、**只回未关闭**；
 * 可见性——项目公开或我是成员才可见（ADMIN 绕过可见性）；条数上限 20；未认证 1002。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DefectMyDefectsTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.myDefects.list")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-mydefects-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("defect.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/defect/db/migration/V1__defect_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from m11_defect");
        db.execute("delete from sys_project_member");
        db.execute("delete from sys_project");
        db.execute("delete from sys_system");
        db.execute("insert into sys_system (id, name, code) values (1, '系统甲', 'sys-a')");
        db.execute("insert into sys_project (id, system_id, name, slug, visibility) values"
                + " (1, 1, '公开项目', 'pub', 'PUBLIC')");
        db.execute("insert into sys_project (id, system_id, name, slug, visibility) values"
                + " (2, 1, '私有项目', 'priv', 'PRIVATE')");
        db.execute("insert into sys_project (id, system_id, name, slug, visibility) values"
                + " (3, 1, '别人的私有项目', 'priv2', 'PRIVATE')");
    }

    @Test
    void returnsOnlyOpenVisibleDefectsAssignedToMe() {
        defect(1, "functional", "公开·开", "alice", "NEW");
        defect(1, "functional", "公开·关", "alice", "CLOSED");
        defect(3, "functional", "私有·非成员", "alice", "NEW");
        defect(2, "api", "私有·成员", "alice", "NEW");
        defect(1, "functional", "别人的", "bob", "NEW");
        db.execute("insert into sys_project_member (project_id, user_id) values (2, 7)");

        List<Map<String, Object>> rows = rows(new MyDefects().handle(ctx(user(7L, "alice", null))));
        assertEquals(2, rows.size(), "只回我名下 + 未关闭 + 可见");
        assertEquals("私有·成员", rows.get(0).get("title"), "按 id 倒序");
        assertEquals("公开·开", rows.get(1).get("title"));
        assertEquals(2L, ((Number) rows.get(0).get("projectId")).longValue(), "带出项目 id");

        assertEquals(3, rows(new MyDefects().handle(ctx(user(7L, "alice", List.of("ADMIN"))))).size(),
                "管理员绕过可见性：跨项目全量（仍限未关闭、限我名下）");
    }

    @Test
    void capsAtTwenty() {
        for (int i = 0; i < 25; i++) {
            defect(1, "functional", "缺陷" + i, "alice", "NEW");
        }
        assertEquals(20, rows(new MyDefects().handle(ctx(user(7L, "alice", null)))).size(), "上限 20");
    }

    @Test
    void requiresAuthentication() {
        assertEquals(1002, code(new MyDefects().handle(ctx(null))));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long defect(long projectId, String workType, String title, String assignee, String status) {
        return db.insert("insert into m11_defect (project_id, work_type, title, severity, status, assignee,"
                        + " is_deleted, create_time, update_time) values (?, ?, ?, '一般', ?, ?, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                Arrays.asList(projectId, workType, title, status, assignee));
    }

    private static Map<String, Object> user(long userId, String username, List<String> roles) {
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("userId", userId);
        u.put("username", username);
        if (roles != null) {
            u.put("roles", roles);
        }
        return u;
    }

    private static ScriptContext ctx(Map<String, Object> user) {
        ScriptContext ctx = new ScriptContext(db);
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars = new LinkedHashMap<>();
        request.params = new LinkedHashMap<>();
        request.body = new LinkedHashMap<>();
        ctx.request = request;
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
