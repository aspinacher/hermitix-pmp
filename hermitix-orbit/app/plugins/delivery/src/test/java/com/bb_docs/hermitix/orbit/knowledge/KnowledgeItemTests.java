package com.bb_docs.hermitix.orbit.knowledge;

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

/**
 * 知识库条目详情 / 编辑 / 删除（{@link KnowledgeItem}）的处理器层用例：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>逐分支钉住——不存在 1004；`GET`（浏览数 +1 并回写、是否已点赞、`method` 缺省当 GET）；
 * `PUT`（标题必填 1001、字段全量更新、`kind` 归一、`pinned` 转 0/1）；`DELETE`（软删）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class KnowledgeItemTests {

    private static final long PROJECT = 5L;
    private static final String TYPE = "performance";
    private static final long ENTRY = 300L;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("knowledge.knowledgeItem.select")) {
            SqlCatalog.loadText("knowledge", Files.readString(
                    Path.of("app/plugins/delivery/sql/knowledge/knowledge.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("knowledge-item-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("knowledge.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/delivery/db/migration/V209__knowledge_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void reseed() {
        for (String table : List.of("knowledge_entry", "knowledge_like")) {
            db.execute("delete from " + table);
        }
        db.execute("insert into knowledge_entry (id, project_id, work_type, kind, title, content, tags, author,"
                        + " pinned, views, likes, create_time, update_time) values (?, ?, ?, 'EXPERIENCE', '标题', '正文',"
                        + " 'a,b', 'alice', 0, 4, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                List.of(ENTRY, PROJECT, TYPE));
    }

    @Test
    void missingEntryRejected() {
        assertEquals(1004, code(run(999999L, "GET", null)), "条目不存在");
    }

    @Test
    void getIncrementsViewsAndReportsLiked() {
        Map<String, Object> data = data(run(ENTRY, "GET", null));
        assertEquals(5, ((Number) data.get("views")).intValue(), "浏览数在返回值里 +1");
        assertEquals(Boolean.FALSE, data.get("liked"), "没点过赞");
        assertEquals(5, ((Number) db.one("select views from knowledge_entry where id = ?",
                List.of(ENTRY)).get("views")).intValue(), "浏览数落库 +1");
    }

    @Test
    void getNullMethodDefaultsToGet() {
        // method 为 null 视为 GET
        Map<String, Object> data = data(run(ENTRY, null, null));
        assertEquals(5, ((Number) data.get("views")).intValue());
        assertEquals(Boolean.FALSE, data.get("liked"));
    }

    @Test
    void getReportsLikedWhenLikeRowExists() {
        db.execute("insert into knowledge_like (entry_id, username, create_time) values (?, 'alice', '2026-01-01 00:00:00')",
                List.of(ENTRY));
        assertEquals(Boolean.TRUE, data(run(ENTRY, "GET", null)).get("liked"));
    }

    @Test
    void putRequiresTitle() {
        assertEquals(1001, code(run(ENTRY, "PUT", new LinkedHashMap<>())), "缺标题");
    }

    @Test
    void putUpdatesFields() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "新标题");
        body.put("kind", "faq");
        body.put("content", "新正文");
        body.put("tags", "c,d");
        body.put("pinned", true);

        Map<String, Object> data = data(run(ENTRY, "PUT", body));
        assertEquals(ENTRY, ((Number) data.get("id")).longValue());

        Map<String, Object> row = db.one("select kind, title, content, tags, pinned from knowledge_entry where id = ?",
                List.of(ENTRY));
        assertEquals("FAQ", row.get("kind"), "kind 归一为大写");
        assertEquals("新标题", row.get("title"));
        assertEquals("新正文", row.get("content"));
        assertEquals("c,d", row.get("tags"));
        assertEquals(1, ((Number) row.get("pinned")).intValue(), "pinned true → 1");
    }

    @Test
    void deleteSoftDeletes() {
        Map<String, Object> data = data(run(ENTRY, "DELETE", null));
        assertEquals(1, ((Number) data.get("deleted")).intValue());

        Map<String, Object> row = db.one("select is_deleted, update_time from knowledge_entry where id = ?",
                List.of(ENTRY));
        assertEquals(1, ((Number) row.get("is_deleted")).intValue());
        assertNotNull(row.get("update_time"), "软删应记 update_time");
        assertEquals(0, count("select count(*) as c from knowledge_entry where id = ? and is_deleted = 0",
                List.of(ENTRY)), "软删后不再被 select 命中");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object run(long id, String method, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = new LinkedHashMap<>(Map.of("id", String.valueOf(id)));
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return new KnowledgeItem().handle(ctx);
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

    private static int count(String sql, List<Object> params) {
        return ((Number) db.one(sql, params).get("c")).intValue();
    }
}
