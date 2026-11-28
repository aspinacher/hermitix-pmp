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
 * 缺陷关联家族（{@link DefectLink} / {@link DefectUnlink}）：真 SQLite（插件 `defect` / `defect_link`）+ 真 SQL 目录。
 *
 * <p>钉三件事：refType 只认 `PERF_EXECUTION` / `CASE` 且**必须有数字 refId**（否则 1001）；
 * 重复关联**幂等**（不产生第二行）；取消关联**限本缺陷**（路径缺陷 id 对不上就删不动）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DefectLinkTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.link.exists")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-link-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("defect.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from m11_defect_link");
        db.execute("delete from m11_defect");
    }

    @Test
    void linkValidatesRefTypeRefIdAndDefect() {
        assertEquals(1004, code(link(999999L, "PERF_EXECUTION", 7)), "缺陷不存在");
        long id = defect("甲");
        assertEquals(1001, code(link(id, "UNKNOWN", 7)), "非法 refType");
        assertEquals(1001, code(link(id, "PERF_EXECUTION", "not-a-number")), "refId 非数字");
        assertEquals(1001, code(link(id, "CASE", null)), "缺 refId");
    }

    @Test
    void linkIsIdempotent() {
        long id = defect("甲");
        assertEquals(true, data(link(id, "PERF_EXECUTION", 7)).get("linked"));
        assertEquals(true, data(link(id, "PERF_EXECUTION", 7)).get("linked"), "重复关联仍回 linked=true");
        assertEquals(1, count(), "同一关联只留一行");

        link(id, "CASE", 7);
        link(id, "PERF_EXECUTION", 8);
        assertEquals(3, count(), "不同类型 / 不同 refId 各算一条");
    }

    @Test
    void unlinkIsScopedToDefect() {
        long a = defect("甲");
        long b = defect("乙");
        link(a, "CASE", 1);
        long linkId = linkId();

        assertEquals(1004, code(unlink(999999L, linkId)), "缺陷不存在");
        assertEquals(true, data(unlink(b, linkId)).get("unlinked"), "路径缺陷 id 对不上");
        assertEquals(1, count(), "别的缺陷下删不动");

        assertEquals(true, data(unlink(a, linkId)).get("unlinked"));
        assertEquals(0, count(), "本缺陷下的关联删掉");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long defect(String title) {
        return db.insert("insert into m11_defect (project_id, work_type, title, severity, status, is_deleted,"
                        + " create_time, update_time) values (?, ?, ?, '一般', 'NEW', 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                Arrays.asList(PROJECT, TYPE, title));
    }

    private static long linkId() {
        return ((Number) db.one("select id from m11_defect_link order by id limit 1").get("id")).longValue();
    }

    private static long count() {
        return ((Number) db.one("select count(1) as c from m11_defect_link").get("c")).longValue();
    }

    private static Object link(long defectId, String refType, Object refId) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (refType != null) {
            body.put("refType", refType);
        }
        if (refId != null) {
            body.put("refId", refId);
        }
        return run(new DefectLink(), pathVars(defectId, null), body);
    }

    private static Object unlink(long defectId, long linkId) {
        return run(new DefectUnlink(), pathVars(defectId, linkId), null);
    }

    private static Map<String, String> pathVars(long defectId, Long linkId) {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(defectId));
        if (linkId != null) {
            vars.put("linkId", String.valueOf(linkId));
        }
        return vars;
    }

    private static Object run(ApiHandler handler, Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = body == null ? "DELETE" : "POST";
        request.pathVars = pathVars;
        request.params = new LinkedHashMap<>();
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return handler.handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) env(raw).get("data");
    }

    private static int code(Object raw) {
        Object code = env(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
