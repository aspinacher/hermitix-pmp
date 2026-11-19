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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 一键清空便签墙（{@link NoteClear}）的**处理器层**用例：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉住「只清这一面墙」：清空按画布软删，**同一工作空间里的另一面墙不受影响**；画布不属于
 * 本作用域（别的工种 / 别的项目 / 不存在）一律 1004，不静默清空。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class NoteClearTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "todo";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.note.softDeleteByCanvas")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("note-clear-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("nc.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from pm_note_canvas");
        db.execute("delete from pm_note");
        db.execute("delete from pm_canvas");
    }

    @Test
    void missingOrUnknownCanvasRejected() {
        assertEquals(1004, code(call(PROJECT, TYPE, null)), "缺 canvas → 1004");
        assertEquals(1004, code(call(PROJECT, TYPE, "9999")), "画布不存在 → 1004");
        assertEquals(1004, code(call(PROJECT, TYPE, "abc")), "画布 id 非数字 → 1004");
    }

    @Test
    void clearsOnlyNotesOnThatCanvas() {
        long wall = canvas(PROJECT, TYPE, "被清的墙");
        long otherWall = canvas(PROJECT, TYPE, "留着的墙");
        long a = note(PROJECT, TYPE, "墙一·甲", wall);
        long b = note(PROJECT, TYPE, "墙一·乙", wall);
        long c = note(PROJECT, TYPE, "墙二·丙", otherWall);

        Map<String, Object> out = data(call(PROJECT, TYPE, String.valueOf(wall)));

        assertEquals(2, ((Number) out.get("removed")).intValue(), "只清这面墙的两条");
        assertEquals(1, deletedOf(a));
        assertEquals(1, deletedOf(b));
        assertEquals(0, deletedOf(c), "另一面墙不受影响");
    }

    @Test
    void canvasOfAnotherScopeIsNotClearable() {
        long foreignWall = canvas(PROJECT, "requirement", "需求墙");
        long note = note(PROJECT, "requirement", "需求便签", foreignWall);

        assertEquals(1004, code(call(PROJECT, TYPE, String.valueOf(foreignWall))),
                "别的工种的画布 → 1004（作用域对不上）");
        assertEquals(0, deletedOf(note), "越界不清空");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long canvas(long projectId, String workType, String name) {
        return db.insert("insert into pm_canvas (project_id, work_type, name, order_index, create_time, update_time)"
                + " values (?, ?, ?, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')", List.of(projectId, workType, name));
    }

    private static long note(long projectId, String workType, String content, long canvasId) {
        long id = db.insert("insert into pm_note (project_id, work_type, content, create_time, update_time)"
                + " values (?, ?, ?, '2026-01-01 00:00:00', '2026-01-01 00:00:00')", List.of(projectId, workType, content));
        db.insert("insert into pm_note_canvas (note_id, canvas_id) values (?, ?)", List.of(id, canvasId));
        return id;
    }

    private static int deletedOf(long noteId) {
        return ((Number) db.one("select is_deleted from pm_note where id = ?", List.of(noteId))
                .get("is_deleted")).intValue();
    }

    private static Object call(long projectId, String workType, String canvasParam) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", projectId);
        ctx.project = project;
        ctx.workType = workType;
        ServerRequest request = new ServerRequest();
        request.method = "DELETE";
        if (canvasParam != null) {
            request.params = new LinkedHashMap<>();
            request.params.put("canvas", canvasParam);
        }
        ctx.request = request;
        return new NoteClear().handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> envelope(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = envelope(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) envelope(raw).get("data");
    }
}
