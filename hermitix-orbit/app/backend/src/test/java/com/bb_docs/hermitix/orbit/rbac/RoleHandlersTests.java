package com.bb_docs.hermitix.orbit.rbac;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 角色 CRUD 家族（{@link RoleCreate} / {@link RoleUpdate} / {@link RoleDelete} / {@link RoleList}）：
 * 真 SQLite（本插件 `sys_role` / `sys_role_permission` + 内核 `sys_user_role`）+ 真 SQL 目录。
 *
 * <p>钉三处不能错的口径：编码须**大写字母开头**且唯一（撞名 1005）；**内置角色（builtin=1）不可改不可删**（1006）；
 * 删角色要**级联清掉它的权限点与用户归属**（否则留下悬空引用）。列表把权限点与用户数按 role_code 归并。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class RoleHandlersTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("rbac.roleCreate.exists")) {
            SqlCatalog.loadText("rbac", Files.readString(
                    Path.of("app/backend/src/main/resources/modules/rbac/sql/rbac.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("role-test");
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
        db.execute("delete from sys_role_permission");
        db.execute("delete from sys_role where builtin = 0");
    }

    // ── 新建 ────────────────────────────────────────────────────────────

    @Test
    void createValidatesCodeAndGuardsDuplicate() {
        assertEquals(1001, code(create(Map.of("name", "测试"))), "缺编码");
        assertEquals(1001, code(create(Map.of("code", "abc", "name", "测试"))), "小写开头");
        assertEquals(1001, code(create(Map.of("code", "1ABC", "name", "测试"))), "数字开头");
        assertEquals(1001, code(create(Map.of("code", "TEST", "name", "  "))), "缺名称");
        long id = createOk(Map.of("code", "TEST_1", "name", "测试角色"));
        assertEquals("TEST_1", db.one("select code from sys_role where id = ?", List.of(id)).get("code"));
        assertEquals(1005, code(create(Map.of("code", "TEST_1", "name", "重复"))), "撞名");
        assertEquals(1005, code(create(Map.of("code", "ADMIN", "name", "撞内置"))), "撞内置编码");
    }

    // ── 编辑 ────────────────────────────────────────────────────────────

    @Test
    void updateRejectsMissingBuiltinAndBlank() {
        assertEquals(1004, code(update(999999L, Map.of("name", "甲"))), "改不存在的");
        assertEquals(1006, code(update(builtinId("ADMIN"), Map.of("name", "改内置"))), "内置不可改");

        long id = createOk(Map.of("code", "T_UP", "name", "旧名"));
        assertEquals(1001, code(update(id, Map.of("name", "   "))), "空名");
        update(id, Map.of("name", "新名", "description", "备注"));
        assertEquals("新名", db.one("select name from sys_role where id = ?", List.of(id)).get("name"));
    }

    // ── 删除（含级联）────────────────────────────────────────────────────

    @Test
    void deleteRejectsMissingBuiltinAndCascades() {
        assertEquals(1004, code(delete(999999L)), "删不存在的");
        assertEquals(1006, code(delete(builtinId("VIEWER"))), "内置不可删");

        long id = createOk(Map.of("code", "T_DEL", "name", "待删"));
        db.insert("insert into sys_role_permission (role_code, permission_code) values ('T_DEL', 'x:y')", List.of());
        db.insert("insert into sys_user_role (user_id, role_code) values (1, 'T_DEL')", List.of());

        assertEquals(true, data(delete(id)).get("deleted"));
        assertNull(db.one("select id from sys_role where id = ?", List.of(id)), "角色删掉");
        assertEquals(0, ((Number) db.one("select count(1) as c from sys_role_permission where role_code = 'T_DEL'")
                .get("c")).intValue(), "级联清权限点");
        assertEquals(0, ((Number) db.one("select count(1) as c from sys_user_role where role_code = 'T_DEL'")
                .get("c")).intValue(), "级联清用户归属");
    }

    // ── 列表 ────────────────────────────────────────────────────────────

    @Test
    void listMergesPermissionsAndUserCounts() {
        long id = createOk(Map.of("code", "T_LIST", "name", "列表角色"));
        db.insert("insert into sys_role_permission (role_code, permission_code) values ('T_LIST', 'a:b')", List.of());
        db.insert("insert into sys_role_permission (role_code, permission_code) values ('T_LIST', 'c:d')", List.of());
        db.insert("insert into sys_user_role (user_id, role_code) values (1, 'T_LIST')", List.of());

        List<Map<String, Object>> rows = rows(run(new RoleList(), null, null));
        Map<String, Object> builtin = find(rows, "ADMIN");
        assertTrue((Boolean) builtin.get("builtin"), "内置角色标记为 true");
        assertEquals(List.of(), builtin.get("permissionCodes"), "内置无归属时给空表");

        Map<String, Object> mine = find(rows, "T_LIST");
        assertEquals(id, ((Number) mine.get("id")).longValue());
        assertFalse((Boolean) mine.get("builtin"));
        assertEquals(List.of("a:b", "c:d"), mine.get("permissionCodes"), "权限点按 role_code 归并");
        assertEquals(1, ((Number) mine.get("userCount")).intValue(), "用户数归并");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Map<String, Object> find(List<Map<String, Object>> rows, String code) {
        for (Map<String, Object> row : rows) {
            if (code.equals(row.get("code"))) {
                return row;
            }
        }
        throw new AssertionError("列表里没有角色：" + code);
    }

    private static long builtinId(String code) {
        return ((Number) db.one("select id from sys_role where code = ?", List.of(code)).get("id")).longValue();
    }

    private static long createOk(Map<String, Object> body) {
        return ((Number) data(run(new RoleCreate(), null, body)).get("id")).longValue();
    }

    private static Object create(Map<String, Object> body) {
        return run(new RoleCreate(), null, body);
    }

    private static Object update(long id, Map<String, Object> body) {
        return run(new RoleUpdate(), id, body);
    }

    private static Object delete(long id) {
        return run(new RoleDelete(), id, null);
    }

    private static Object run(ApiHandler handler, Long id, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        if (id != null) {
            request.pathVars.put("id", String.valueOf(id));
        }
        request.body = new LinkedHashMap<>();
        if (body != null) {
            request.body.putAll(body);
        }
        ctx.request = request;
        return handler.handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) env(raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = env(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) env(raw).get("data");
    }
}
