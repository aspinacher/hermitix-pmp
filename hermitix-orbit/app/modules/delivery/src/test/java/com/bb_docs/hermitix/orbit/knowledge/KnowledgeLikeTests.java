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

/**
 * 知识库点赞 / 取消（{@link KnowledgeLike}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉三件事：一条知识对**一个用户最多一赞**（再点即取消，`liked` 翻转）；**主表 likes 计数随加减且不为负**；
 * 越权口——**别的项目 / 别的工种 / 已删的条目点赞即 1004**，未登录（无用户）即 1003。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class KnowledgeLikeTests {

    private static final long PROJECT = 1L;
    private static final String WORK_TYPE = "requirement";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("knowledge.knowledgeLike.exists")) {
            SqlCatalog.loadText("knowledge", Files.readString(
                    Path.of("app/modules/delivery/sql/knowledge/knowledge.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("knowledge-like-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("like.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/delivery/db/migration/V209__knowledge_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from knowledge_like");
        db.execute("delete from knowledge_entry");
    }

    @Test
    void rejectsMissingEntry() {
        assertEquals(1004, code(call(999999L, "alice")), "条目 id 不存在");
    }

    @Test
    void rejectsEntryInOtherScope() {
        long otherProject = addEntry(2L, WORK_TYPE, 0);
        assertEquals(1004, code(call(otherProject, "alice")), "别的项目 → 越权口");
        long otherWorkType = addEntry(PROJECT, "performance", 0);
        assertEquals(1004, code(call(otherWorkType, "alice")), "别的工种 → 越权口");
    }

    @Test
    void rejectsDeletedEntry() {
        assertEquals(1004, code(call(addEntry(PROJECT, WORK_TYPE, 1), "alice")), "已删条目不可点赞");
    }

    @Test
    void requiresLogin() {
        long entry = addEntry(PROJECT, WORK_TYPE, 0);
        assertEquals(1003, code(call(entry, null)), "无用户 → 1003");
    }

    @Test
    void firstLikeInsertsAndIncrementsCount() {
        long entry = addEntry(PROJECT, WORK_TYPE, 0);
        Map<String, Object> out = data(call(entry, "alice"));

        assertEquals(true, out.get("liked"));
        assertEquals(1, ((Number) out.get("likes")).intValue());
        assertEquals(1, ((Number) db.one("select count(1) as c from knowledge_like where entry_id = ?",
                List.of(entry)).get("c")).intValue(), "落一行点赞记录");
    }

    @Test
    void secondLikeTogglesOff() {
        long entry = addEntry(PROJECT, WORK_TYPE, 0);
        call(entry, "alice");

        Map<String, Object> out = data(call(entry, "alice"));
        assertEquals(false, out.get("liked"), "再点即取消");
        assertEquals(0, ((Number) out.get("likes")).intValue());
        assertEquals(0, ((Number) db.one("select count(1) as c from knowledge_like where entry_id = ?",
                List.of(entry)).get("c")).intValue(), "点赞记录被删");
    }

    @Test
    void unlikeNeverDrivesCountNegative() {
        long entry = addEntry(PROJECT, WORK_TYPE, 0);
        call(entry, "alice");
        db.execute("update knowledge_entry set likes = 0 where id = ?", List.of(entry));

        assertEquals(0, ((Number) data(call(entry, "alice")).get("likes")).intValue(), "取消时计数兜底不为负");
    }

    @Test
    void differentUsersLikeIndependently() {
        long entry = addEntry(PROJECT, WORK_TYPE, 0);
        call(entry, "alice");
        assertEquals(2, ((Number) data(call(entry, "bob")).get("likes")).intValue(), "两人各记一赞");

        assertEquals(1, ((Number) data(call(entry, "alice")).get("likes")).intValue(), "alice 取消只减自己那一赞");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long addEntry(long projectId, String workType, int deleted) {
        return db.insert("insert into knowledge_entry (project_id, work_type, kind, title, likes, is_deleted)"
                        + " values (?, ?, 'EXPERIENCE', '标题', 0, ?)",
                List.of(projectId, workType, deleted));
    }

    private static Object call(long entryId, String username) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = WORK_TYPE;
        if (username != null) {
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("username", username);
            ctx.user = user;
        }
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(entryId));
        ctx.request = request;
        return new KnowledgeLike().handle(ctx);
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
