package com.bb_docs.hermitix.orbit.docs;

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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 文档分享家族（{@link DocShareCreate} / {@link DocShareGet} / {@link DocShareDelete} / {@link PublicDocGet}）：
 * 真 SQLite（插件 `doc_document` / `doc_scope` / `doc_share`）+ 真 SQL 目录，直调 handler。
 *
 * <p>钉四件事：分享只对**团队文档**成立（个人文档无 doc_scope 行 → 1004）；重复分享**换新 token**
 * 且旧链接即刻失效（一个文档只留一条）；取分享 token 没分享时返回 null；匿名 {@code /public/docs/{token}}
 * 按 token 取标题 + 正文，取消分享后即 1004。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DocsShareTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static final String TYPE_PATH = "/api/v1/projects/1/docs";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("docs.share.insert")) {
            SqlCatalog.loadText("docs", Files.readString(
                    Path.of("app/modules/delivery/sql/docs/docs.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("docs-share-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("docs.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/delivery/db/migration/V206__docs_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from doc_share");
        db.execute("delete from doc_scope");
        db.execute("delete from doc_node");
        db.execute("delete from doc_meta");
        db.execute("delete from doc_document");
    }

    @Test
    void shareRoundTripThenRevokeMakesTokenDead() {
        long id = teamDoc("分享我");
        assertNull(data(shareGet(id)).get("token"), "没分享时 token 为空");

        String token = (String) data(shareCreate(id)).get("token");
        assertNotNull(token);
        assertEquals(token, data(shareGet(id)).get("token"), "取回同一 token");

        Map<String, Object> publicDoc = data(publicGet(token));
        assertEquals("分享我", publicDoc.get("title"));
        assertEquals("MARKDOWN", publicDoc.get("kind"));

        assertEquals(true, data(shareDelete(id)).get("revoked"));
        assertNull(db.one("select token from doc_share where document_id = ?", List.of(id)), "token 行删掉");
        assertEquals(1004, code(publicGet(token)), "旧链接即刻失效");
    }

    @Test
    void shareCreateReplacesOldToken() {
        long id = teamDoc("甲");
        String first = (String) data(shareCreate(id)).get("token");
        String second = (String) data(shareCreate(id)).get("token");

        assertNotEquals(first, second, "重复分享换新 token");
        assertEquals(1, count(), "一个文档只留一条分享");
        assertEquals(1004, code(publicGet(first)), "旧 token 取不到");
        assertEquals("甲", data(publicGet(second)).get("title"));
    }

    @Test
    void shareRejectsMissingDocAndUnknownToken() {
        assertEquals(1004, code(shareCreate(999999L)), "分享不存在的文档");
        assertEquals(1004, code(shareGet(999999L)));
        assertEquals(1004, code(shareDelete(999999L)));
        assertEquals(1004, code(publicGet("no-such-token")), "未知 token");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long teamDoc(String title) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        return ((Number) data(new DocCreate().handle(ctx(TYPE_PATH, "POST", null, null, body)))
                .get("id")).longValue();
    }

    private static long count() {
        return ((Number) db.one("select count(1) as c from doc_share").get("c")).longValue();
    }

    private static Object shareCreate(long id) {
        return new DocShareCreate().handle(ctx(TYPE_PATH, "POST", idPath(id), null, null));
    }

    private static Object shareGet(long id) {
        return new DocShareGet().handle(ctx(TYPE_PATH, "GET", idPath(id), null, null));
    }

    private static Object shareDelete(long id) {
        return new DocShareDelete().handle(ctx(TYPE_PATH, "DELETE", idPath(id), null, null));
    }

    private static Object publicGet(String token) {
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("token", token);
        return new PublicDocGet().handle(ctx("/api/v1/public/docs/" + token, "GET", pathVars, null, null));
    }

    private static Map<String, String> idPath(long id) {
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(id));
        return pathVars;
    }

    private static ScriptContext ctx(String path, String method, Map<String, String> pathVars,
                                     Map<String, String> params, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", 7L);
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.params = params == null ? new LinkedHashMap<>() : new LinkedHashMap<>(params);
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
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
