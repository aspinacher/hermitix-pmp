package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用户详情 {@link UserDetail}（`GET /api/v1/users/{id}`）：真 SQLite（内核 `sys_user` / `sys_user_role`
 * + 本插件 `sys_role`）+ 真 SQL 目录，直调 handler。
 *
 * <p>钉三处装配口径：① 不存在的 id → 1004；② `enabled` 出参归一为**布尔**（库里存 0/1）；
 * ③ `roleNames` 是**角色的显示名**，角色在 `sys_role` 里查不到名（LEFT JOIN 落空）时回落 `roleCode`——
 * 否则页面上会显示空白角色行。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class UserDetailTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("rbac.userDetail.select")) {
            SqlCatalog.loadText("rbac", Files.readString(
                    Path.of("app/backend/src/main/resources/modules/rbac/sql/rbac.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("user-detail-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("rbac.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/modules/rbac/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from sys_user_role");
        db.execute("delete from sys_role where builtin = 0");
        db.execute("delete from sys_user");
    }

    @Test
    void missingUserReturns1004() {
        assertEquals(1004, code(new UserDetail().handle(ctx(999999L))));
    }

    @Test
    void detailAssemblesRolesAndNormalizesEnabled() {
        long uid = db.insert("insert into sys_user (username, password, nickname, email, enabled)"
                + " values ('alice', 'x', '爱丽丝', 'a@corp.com', 1)", List.of());
        db.execute("insert into sys_role (code, name, builtin) values ('MAINTAINER', '维护者', 0)", List.of());
        db.execute("insert into sys_role (code, name, builtin) values ('GHOST', '幽灵', 0)", List.of());
        db.execute("insert into sys_user_role (user_id, role_code) values (?, 'MAINTAINER')", List.of(uid));
        // 归属角色在 sys_role 里查不到名 → LEFT JOIN 落空 → roleNames 回落 roleCode
        db.execute("insert into sys_user_role (user_id, role_code) values (?, 'ORPHAN')", List.of(uid));

        Map<String, Object> data = data(new UserDetail().handle(ctx(uid)));
        assertEquals("alice", data.get("username"));
        assertEquals("爱丽丝", data.get("nickname"));
        assertEquals("a@corp.com", data.get("email"));
        assertTrue((Boolean) data.get("enabled"), "enabled 出参归一为布尔");
        assertEquals(List.of("MAINTAINER", "ORPHAN"), data.get("roles"), "角色码按归属列出");
        assertEquals(List.of("维护者", "ORPHAN"), data.get("roleNames"),
                "查得到名用名，查不到回落角色码（不留空白行）");
    }

    @Test
    void disabledUserAndNoRoles() {
        long uid = db.insert("insert into sys_user (username, password, enabled) values ('bob', 'x', 0)",
                List.of());

        Map<String, Object> data = data(new UserDetail().handle(ctx(uid)));
        assertFalse((Boolean) data.get("enabled"), "enabled=0 → false");
        assertEquals(List.of(), data.get("roles"), "无归属 → 空名单");
        assertEquals(List.of(), data.get("roleNames"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static ScriptContext ctx(long id) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars.put("id", String.valueOf(id));
        context.request = request;
        return context;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
