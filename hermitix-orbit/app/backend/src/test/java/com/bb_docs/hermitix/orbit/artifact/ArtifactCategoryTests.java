package com.bb_docs.hermitix.orbit.artifact;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 制品分类目录的增删改查（{@link ArtifactCategoryHandler}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉住三件事：① **增删改**真的能落库（用户要的是「分类能自定义」）；
 * ② **还有制品在用时不可删**（否则那些制品变成没归属的孤儿）；
 * ③ **无内置预置**（S-275）——表空即空清单，没有任何写死的分类，全部用户自建。</p>
 *
 * @author aspinacher
 * @since 2026-11-08
 */
class ArtifactCategoryTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("artifact.category.list")) {
            SqlCatalog.loadText("artifact", Files.readString(
                    Path.of("app/modules/artifact/sql/artifact.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("artifact-category-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ac.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // 内核建表（含 `sys_config`——种子要从那儿读配置键）+ 本插件建表
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/artifact/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from artifact_category");
        db.execute("delete from artifact");
    }

    @Test
    void createsCategory() {
        Map<String, Object> out = data(call("POST", null, body(
                "code", "DB-SCRIPT", "name", "数据库脚本", "description", "初始化与补丁脚本",
                "extensions", "sql,ddl")));
        assertEquals("DB-SCRIPT", out.get("code"));
        assertEquals("数据库脚本", out.get("name"));
        assertEquals("sql,ddl", out.get("extensions"));
        assertEquals(1, customCount());
    }

    @Test
    void rejectsInvalidCode() {
        assertEquals(1001, code(call("POST", null, body("code", "小写", "name", "x"))));
        assertEquals(1001, code(call("POST", null, body("code", "", "name", "x"))));
        assertEquals(1001, code(call("POST", null, body("code", "OK", "name", ""))), "名称不能为空");
        assertEquals(0, customCount());
    }

    @Test
    void rejectsDuplicateCode() {
        assertEquals(0, code(call("POST", null, body("code", "MINE", "name", "我的"))));
        assertEquals(1005, code(call("POST", null, body("code", "MINE", "name", "又一个"))),
                "同 code 已存在 → 1005（不静默覆盖）");
        assertEquals(1, customCount());
    }

    @Test
    void updatesCategoryButNotItsCode() {
        Map<String, Object> created = data(call("POST", null, body("code", "MINE", "name", "我的")));
        long id = ((Number) created.get("id")).longValue();

        assertEquals(0, code(call("POST", String.valueOf(id), body(
                "id", id, "code", "MINE", "name", "我的分类", "sortOrder", 3))));
        assertEquals("我的分类", nameOf(id));

        // 改 code → 拒绝（它被制品与其它域引用着，改了会让那些引用静默失效）
        assertEquals(1001, code(call("POST", String.valueOf(id), body(
                "id", id, "code", "MINE2", "name", "我的分类"))));
        assertEquals("MINE", codeOf(id), "code 没被改");
    }

    @Test
    void deletesCustomCategory() {
        Map<String, Object> created = data(call("POST", null, body("code", "MINE", "name", "我的")));
        long id = ((Number) created.get("id")).longValue();
        assertEquals(0, code(call("DELETE", String.valueOf(id), null)));
        assertEquals(0, customCount());
    }

    /** 改 / 删**不存在的**分类 → 1004（不静默当成功——那会让人以为改掉了）。 */
    @Test
    void updatingOrDeletingMissingCategoryIsRejected() {
        assertEquals(1004, code(call("POST", "999999", body(
                "id", 999999, "code", "MINE", "name", "我的"))), "改不存在的 → 1004");
        assertEquals(1004, code(call("DELETE", "999999", null)), "删不存在的 → 1004");
    }

    /** S-275：无「内置不可删」——任何分类（只要没有制品挂在下面）用户都可删。 */
    @Test
    void anyCategoryIsDeletableWhenNoArtifacts() {
        Map<String, Object> created = data(call("POST", null, body("code", "ENGINE", "name", "压测引擎")));
        long id = ((Number) created.get("id")).longValue();
        assertEquals(0, code(call("DELETE", String.valueOf(id), null)), "没有制品挂着 → 可删");
        assertEquals(0, idOf("ENGINE"), "删了就是删了（软删不出现在清单）");
    }

    @Test
    void categoryWithArtifactsCannotBeDeleted() {
        data(call("POST", null, body("code", "MOCK", "name", "挡板包")));
        db.execute("insert into artifact (category, name, filename, store_key, size_bytes, create_time)"
                + " values ('MOCK', '挡板包', 'x.jar', 'k', 0, '2026-01-01 00:00:00')");
        long id = idOf("MOCK");
        assertEquals(1005, code(call("DELETE", String.valueOf(id), null)),
                "还有制品在这个分类下 → 不许删（否则那些制品变成没归属的孤儿）");
    }

    /** S-275：表空就是空清单——没有任何写死的分类、也没有补种。 */
    @Test
    void emptyTableMeansNoCategories() {
        List<Map<String, Object>> rows = rows(call("GET", null, null));
        assertTrue(rows.isEmpty(), "表空 → 清单空（无内置预置、无补种）");
    }

    @Test
    void listIsSortedAndOnlyLiveRows() {
        data(call("POST", null, body("code", "ZZZ", "name", "Z")));
        data(call("POST", null, body("code", "AAA", "name", "A")));
        db.execute("insert into artifact_category (code, name, builtin, sort_order, is_deleted)"
                + " values ('GONE', '删了的', 0, 1, 1)");
        List<Map<String, Object>> rows = rows(call("GET", null, null));
        assertTrue(rows.stream().noneMatch(r -> "GONE".equals(r.get("code"))), "软删的不该出现");
        assertEquals("AAA", rows.get(0).get("code"), "按排序（sort_order 相同 → code）排");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    /** 自定义分类的条数（**不含内置四类**）。 */
    private static int customCount() {
        return ((Number) db.one("select count(*) as c from artifact_category where is_deleted = 0 and builtin = 0")
                .get("c")).intValue();
    }

    private static long idOf(String code) {
        Map<String, Object> row = db.one(
                "select id from artifact_category where code = ? and is_deleted = 0", List.of(code));
        return row == null ? 0 : ((Number) row.get("id")).longValue();
    }

    private static String nameOf(long id) {
        return String.valueOf(db.one("select name from artifact_category where id = ?", List.of(id)).get("name"));
    }

    private static String codeOf(long id) {
        return String.valueOf(db.one("select code from artifact_category where id = ?", List.of(id)).get("code"));
    }

    private static Map<String, Object> body(Object... pairs) {
        Map<String, Object> body = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            body.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return body;
    }

    private static Object call(String method, String id, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = "/api/v1/artifact-categories";
        request.pathVars = new LinkedHashMap<>();
        if (id != null) {
            request.pathVars.put("id", id);
        }
        request.body = body == null ? new LinkedHashMap<>() : new LinkedHashMap<>(body);
        ctx.request = request;
        return new ArtifactCategoryHandler().handle(ctx);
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
        Object data = env(raw).get("data");
        assertNotNull(data, "成功时必须有 data");
        return (Map<String, Object>) data;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        Object data = env(raw).get("data");
        return (List<Map<String, Object>>) data;
    }
}
