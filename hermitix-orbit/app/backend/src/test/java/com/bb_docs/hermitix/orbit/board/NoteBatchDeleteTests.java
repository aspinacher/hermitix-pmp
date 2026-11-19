package com.bb_docs.hermitix.orbit.board;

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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 项目便签批量删除（{@link NoteBatchDelete}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉「只删本工作空间」这条越权线：**别的项目 / 别的工种的便签删不动**（计数不含它们），数字串 id 也认，
 * 空名单（或全是非数字）即 1001——不静默成功。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class NoteBatchDeleteTests {

    private static final long PROJECT = 1L;
    private static final String WORK_TYPE = "todo";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.note.softDeleteGuarded")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("board-note-batch-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("board.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/project-board/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from pm_note");
    }

    @Test
    void rejectsEmptySelection() {
        assertEquals(1001, code(call(Map.of("ids", List.of()))), "空名单");
        assertEquals(1001, code(call(new LinkedHashMap<>())), "缺 ids");
        assertEquals(1001, code(call(Map.of("ids", "not-a-list"))), "非列表");
        assertEquals(1001, code(call(Map.of("ids", List.of("abc")))), "全是非数字");
    }

    @Test
    void deletesOnlyNotesInOwnScope() {
        long mine1 = addNote(PROJECT, WORK_TYPE, 0);
        long mine2 = addNote(PROJECT, WORK_TYPE, 0);
        long otherProject = addNote(2L, WORK_TYPE, 0);
        long otherWorkType = addNote(PROJECT, "requirement", 0);
        long gone = addNote(PROJECT, WORK_TYPE, 1);

        Map<String, Object> out = data(call(Map.of("ids",
                List.of(mine1, mine2, otherProject, otherWorkType, gone))));
        assertEquals(2, ((Number) out.get("deleted")).intValue(), "只算本作用域内活着的两条");
        assertEquals(1, deletedOf(mine1));
        assertEquals(1, deletedOf(mine2));
        assertEquals(0, deletedOf(otherProject), "别的项目不碰");
        assertEquals(0, deletedOf(otherWorkType), "别的工种不碰");
    }

    @Test
    void acceptsNumericStringIds() {
        long mine = addNote(PROJECT, WORK_TYPE, 0);
        List<Object> ids = new ArrayList<>();
        ids.add(String.valueOf(mine));

        assertEquals(1, ((Number) data(call(Map.of("ids", ids))).get("deleted")).intValue(), "数字串 id 也认");
        assertEquals(1, deletedOf(mine));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static int deletedOf(long noteId) {
        return ((Number) db.one("select is_deleted from pm_note where id = ?", List.of(noteId))
                .get("is_deleted")).intValue();
    }

    private static long addNote(long projectId, String workType, int deleted) {
        return db.insert("insert into pm_note (project_id, work_type, content, is_deleted)"
                + " values (?, ?, '内容', ?)", List.of(projectId, workType, deleted));
    }

    private static Object call(Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = WORK_TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return new NoteBatchDelete().handle(ctx);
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
