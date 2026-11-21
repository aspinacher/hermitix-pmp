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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 部门 CRUD 家族（{@link DepartmentCreate} / {@link DepartmentUpdate} / {@link DepartmentDelete} /
 * {@link DepartmentList} / {@link DepartmentOptions}）：真 SQLite（内核 `sys_department` / `sys_user`）+ 真 SQL 目录。
 *
 * <p>钉三处不能错的口径：新建 / 改名都要**名非空且不撞名**（1005），改名要**级联改掉用户上存的旧部门名**
 * （`sys_user.department` 存的是名字，不级联会留下对不上的悬空值）；删除时**部门下还有人就不许删**（1005）。
 * 列表带人数、可选项只回名字。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DepartmentHandlersTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("rbac.department.existsByName")) {
            SqlCatalog.loadText("rbac", Files.readString(
                    Path.of("app/backend/src/main/resources/modules/rbac/sql/rbac.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("department-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("rbac.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from sys_user");
        db.execute("delete from sys_department");
    }

    // ── 新建 ────────────────────────────────────────────────────────────

    @Test
    void createValidatesAndGuardsDuplicate() {
        assertEquals(1001, code(create("   ", null)), "空名");
        assertEquals(1001, code(create("x".repeat(65), null)), "过长");
        long id = createOk("研发部", "写代码的");
        assertEquals("研发部", db.one("select name from sys_department where id = ?", List.of(id)).get("name"));
        assertEquals(0, ((Number) db.one("select sort_order as s from sys_department where id = ?", List.of(id))
                .get("s")).intValue(), "sortOrder 缺省 0");
        assertEquals(1005, code(create("研发部", null)), "撞名");
    }

    // ── 改名（含级联）────────────────────────────────────────────────────

    @Test
    void updateRejectsMissingBlankAndDuplicate() {
        long a = createOk("甲", null);
        createOk("乙", null);
        assertEquals(1004, code(update(999999L, Map.of("name", "丙"))), "改不存在的");
        assertEquals(1001, code(update(a, Map.of("name", "  "))), "空名");
        assertEquals(1005, code(update(a, Map.of("name", "乙"))), "改成别人的名");
        assertEquals(a, ((Number) data(update(a, Map.of("name", "甲"))).get("id")).longValue(),
                "改成自己的名不算撞");
    }

    @Test
    void updateCascadesRenameToUsers() {
        long id = createOk("旧部门", null);
        addUser("u1", "旧部门");
        addUser("u2", null);

        update(id, Map.of("name", "新部门"));
        assertEquals("新部门", db.one("select department as d from sys_user where username = 'u1'").get("d"),
                "改名级联到用户");
    }

    // ── 删除 ────────────────────────────────────────────────────────────

    @Test
    void deleteRejectsMissingAndNonEmptyDepartment() {
        assertEquals(1004, code(delete(999999L)), "删不存在的");
        long id = createOk("有人的部门", null);
        addUser("u1", "有人的部门");
        assertEquals(1005, code(delete(id)), "还有人 → 不许删");
        assertEquals(1, ((Number) db.one("select count(1) as c from sys_department where id = ?", List.of(id))
                .get("c")).intValue(), "守护时部门仍在");

        db.execute("update sys_user set department = null where username = 'u1'");
        assertEquals(true, data(delete(id)).get("deleted"));
        assertNull(db.one("select id from sys_department where id = ?", List.of(id)), "没人后删掉");
    }

    // ── 列表 / 可选项 ────────────────────────────────────────────────────

    @Test
    void listReturnsRowsWithUserCounts() {
        long b = createOk("乙部", null);
        createOk("甲部", null);
        addUser("u1", "甲部");
        addUser("u2", "甲部");

        List<Map<String, Object>> rows = rows(run(new DepartmentList(), null, null));
        assertEquals(2, rows.size());
        assertEquals("乙部", rows.get(0).get("name"), "按 sort_order 再 id");
        assertEquals(b, ((Number) rows.get(0).get("id")).longValue());
        assertEquals(2, ((Number) rows.get(1).get("userCount")).intValue(), "甲部两人");
    }

    @Test
    void optionsReturnNamesOnly() {
        createOk("甲部", "描述");
        List<Map<String, Object>> rows = rows(run(new DepartmentOptions(), null, null));
        assertEquals(1, rows.size());
        assertEquals("甲部", rows.get(0).get("name"));
        assertEquals(1, rows.get(0).size(), "只回部门名");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void addUser(String username, String department) {
        db.insert("insert into sys_user (username, password, department) values (?, 'p', ?)",
                Arrays.asList(username, department));
    }

    private static long createOk(String name, String description) {
        return ((Number) data(create(name, description)).get("id")).longValue();
    }

    private static Object create(String name, String description) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("description", description);
        return run(new DepartmentCreate(), null, body);
    }

    private static Object update(long id, Map<String, Object> body) {
        return run(new DepartmentUpdate(), id, body);
    }

    private static Object delete(long id) {
        return run(new DepartmentDelete(), id, null);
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
