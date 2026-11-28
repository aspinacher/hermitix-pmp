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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 缺陷附件家族（{@link DefectAttachAdd} / {@link DefectAttachments} / {@link DefectAttachRemove}）：
 * 真 SQLite（插件 `defect` / `defect_attachment`）+ 真 SQL 目录。
 *
 * <p>钉四件事：附件依赖已存在且**同工作空间**的缺陷（否则 1004）；缺上传 token 即 1001；
 * 列表每条回**匿名可取**的 `/api/v1/public/files/{token}`；删除只删**关联行**且**限本缺陷**
 * （路径里的缺陷 id 对不上就删不动）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DefectAttachmentTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.attachment.list")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-attach-test");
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
        db.execute("delete from m11_defect_attachment");
        db.execute("delete from m11_defect");
    }

    // ── 关联 ────────────────────────────────────────────────────────────

    @Test
    void addRejectsMissingDefectAndMissingToken() {
        assertEquals(1004, code(add(999999L, Map.of("token", "t"))), "缺陷不存在");
        long id = defect("甲");
        assertEquals(1001, code(add(id, Map.of("filename", "log.txt"))), "缺上传 token");
    }

    @Test
    void addStoresMetadataAndReturnsPublicUrl() {
        long id = defect("甲");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", "tok-1");
        body.put("filename", "log.txt");
        body.put("contentType", "text/plain");
        body.put("size", 42);

        Map<String, Object> out = data(add(id, body));
        assertEquals("/api/v1/public/files/tok-1", out.get("url"), "回匿名可取地址");
        long attachmentId = ((Number) out.get("id")).longValue();

        Map<String, Object> row = db.one("select token, filename, content_type as ct, size, uploader"
                + " from m11_defect_attachment where id = ?", List.of(attachmentId));
        assertEquals("tok-1", row.get("token"));
        assertEquals("log.txt", row.get("filename"));
        assertEquals("text/plain", row.get("ct"));
        assertEquals(42, ((Number) row.get("size")).intValue());
        assertEquals("alice", row.get("uploader"), "上传人取当前用户");
    }

    // ── 列表 ────────────────────────────────────────────────────────────

    @Test
    void listIsNewestFirstAndCarriesUrl() {
        long id = defect("甲");
        add(id, Map.of("token", "a"));
        add(id, Map.of("token", "b"));

        List<Map<String, Object>> rows = rows(list(id));
        assertEquals(2, rows.size());
        assertEquals("b", rows.get(0).get("token"), "id 倒序：最新在前");
        assertEquals("/api/v1/public/files/b", rows.get(0).get("url"));
        assertEquals(1004, code(list(999999L)), "缺陷不存在");
    }

    // ── 删除 ────────────────────────────────────────────────────────────

    @Test
    void removeOnlyDeletesOwnDefectsRow() {
        long a = defect("甲");
        long b = defect("乙");
        long attachmentId = ((Number) data(add(a, Map.of("token", "t"))).get("id")).longValue();

        assertEquals(true, data(remove(b, attachmentId)).get("deleted"), "别的缺陷下删同名 id");
        assertEquals(1, count(), "不属于 B 的关联行删不动");

        assertEquals(true, data(remove(a, attachmentId)).get("deleted"));
        assertEquals(0, count(), "本缺陷下的关联行删掉");

        assertEquals(1004, code(remove(999999L, attachmentId)), "缺陷不存在");
        assertEquals(true, data(remove(a, 999999L)).get("deleted"), "删不存在的附件也回 deleted=true（幂等）");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long defect(String title) {
        return db.insert("insert into m11_defect (project_id, work_type, title, severity, status, is_deleted,"
                        + " create_time, update_time) values (?, ?, ?, '一般', 'NEW', 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                Arrays.asList(PROJECT, TYPE, title));
    }

    private static long count() {
        return ((Number) db.one("select count(1) as c from m11_defect_attachment").get("c")).longValue();
    }

    private static Object add(long defectId, Map<String, Object> body) {
        return run(new DefectAttachAdd(), pathVars(defectId, null), body);
    }

    private static Object list(long defectId) {
        return run(new DefectAttachments(), pathVars(defectId, null), null);
    }

    private static Object remove(long defectId, long attachmentId) {
        return run(new DefectAttachRemove(), pathVars(defectId, attachmentId), null);
    }

    private static Map<String, String> pathVars(long defectId, Long attachmentId) {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(defectId));
        if (attachmentId != null) {
            vars.put("attachmentId", String.valueOf(attachmentId));
        }
        return vars;
    }

    private static Object run(Object handler, Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = body == null ? "GET" : "POST";
        request.pathVars = pathVars;
        request.params = new LinkedHashMap<>();
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ((com.bb_docs.hermitix.orbit.spi.ApiHandler) handler).handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) env(raw).get("data");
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
