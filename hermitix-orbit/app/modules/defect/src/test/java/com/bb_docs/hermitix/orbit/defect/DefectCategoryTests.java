package com.bb_docs.hermitix.orbit.defect;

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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 缺陷类型字典的**名称唯一性**（S-173）：真 SQLite + 真 SQL 目录，直调 {@link DefectCategoryHandler}。
 *
 * <p>这一档的处理器查重早已在（create 用 {@code defect.category.exists}、update 用 {@code existsExcl}），
 * S-173 补的是**数据库层唯一键**（两方言、含 {@code is_deleted}）与**软删改写 name 释放键**——
 * 它钉住的是「脚本查重之外，DB 也不许并发/绕过插入同工作类型下的同名行」。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DefectCategoryTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.category.insert")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-category-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("cat.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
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
        db.execute("delete from m11_defect_category");
    }

    @Test
    void duplicateNameInSameWorkTypeRejected() {
        assertEquals(0, code(post("functional", "环境")));
        assertEquals(1001, code(post("functional", "环境")), "同工作类型下重名应被脚本查重拦");
    }

    @Test
    void sameNameAllowedInDifferentWorkType() {
        assertEquals(0, code(post("functional", "环境")));
        assertEquals(0, code(post("performance", "环境")), "不同工作类型可同名");
    }

    @Test
    void softDeleteReleasesNameForRecreate() {
        long id = ((Number) data(post("functional", "甲")).get("id")).longValue();
        assertEquals(0, code(delete(id)));

        String name = String.valueOf(db.one("select name from m11_defect_category where id = ?",
                List.of(id)).get("name"));
        assertTrue(name.startsWith("甲#deleted#"), "软删应改写 name 释放唯一键，实为：" + name);
        assertEquals(0, code(post("functional", "甲")), "删过的名应能再用");
    }

    @Test
    void dbUniqueKeyRejectsBypassingDuplicate() {
        insert("functional", "X");
        assertThrows(Exception.class, () -> insert("functional", "X"),
                "绕过脚本直插同工作类型同名行，DB 唯一键应拦住");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object post(String workType, String name) {
        ScriptContext ctx = base();
        ctx.request.method = "POST";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("workType", workType);
        body.put("name", name);
        ctx.request.body = body;
        return new DefectCategoryHandler().handle(ctx);
    }

    private static Object delete(long id) {
        ScriptContext ctx = base();
        ctx.request.method = "DELETE";
        ctx.request.pathVars = new LinkedHashMap<>(Map.of("id", String.valueOf(id)));
        ctx.request.body = new LinkedHashMap<>();
        return new DefectCategoryHandler().handle(ctx);
    }

    private static ScriptContext base() {
        ScriptContext ctx = new ScriptContext(db);
        ctx.request = new ServerRequest();
        return ctx;
    }

    private static void insert(String workType, String name) {
        db.execute("insert into m11_defect_category (work_type, name, color, order_index, enabled,"
                        + " create_time, update_time, is_deleted) values (?, ?, null, 0, 1, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                List.of(workType, name));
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
