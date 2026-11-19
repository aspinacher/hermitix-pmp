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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 项目便签列表（{@link NoteList}）的**处理器层**用例：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>两个作用域是两种查看方式，钉住各自的行集与越权线：**工作类型级**（`.../notes`）无 `canvas`
 * 参数时列全工种便签、给了就按画布过滤；**项目级**（`.../project-notes`）按画布跨工种聚合，且
 * 画布必须属于本项目——不然 1004。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class NoteListTests {

    private static final long PROJECT = 1L;
    private static final long OTHER_PROJECT = 2L;
    private static final String TYPE = "todo";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.note.selectBase")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("note-list-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("nl.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
    void workTypeScopeReturnsWholeWorkspace() {
        long canvas = canvas(PROJECT, TYPE, "墙一");
        note(PROJECT, TYPE, "挂在画布上", canvas);
        note(PROJECT, TYPE, "没挂画布的老便签", null);

        List<Map<String, Object>> rows = list(call("/notes", TYPE, Map.of(), PROJECT));

        assertEquals(2, rows.size(), "无 canvas 参数 → 列全工种的便签（含未挂画布的）");
    }

    @Test
    void workTypeScopeFiltersByCanvasParam() {
        long first = canvas(PROJECT, TYPE, "墙一");
        long second = canvas(PROJECT, TYPE, "墙二");
        note(PROJECT, TYPE, "在墙一", first);
        note(PROJECT, TYPE, "在墙二", second);

        List<Map<String, Object>> rows = list(call("/notes", TYPE, Map.of("canvas", String.valueOf(second)), PROJECT));

        assertEquals(1, rows.size(), "给了 canvas → 只列该画布的便签");
        assertEquals("在墙二", rows.get(0).get("content"));
    }

    @Test
    void projectScopeRejectsUnknownCanvas() {
        assertEquals(1004, code(call("/project-notes", null, Map.of(), PROJECT)), "缺 canvas → 1004");
        assertEquals(1004, code(call("/project-notes", null, Map.of("canvas", "9999"), PROJECT)),
                "画布不存在 → 1004");
        assertEquals(1004, code(call("/project-notes", null, Map.of("canvas", "abc"), PROJECT)),
                "画布 id 非数字 → 1004");
    }

    @Test
    void projectScopeAggregatesAcrossWorkTypesOfProject() {
        long requirementCanvas = canvas(PROJECT, "requirement", "需求墙");
        note(PROJECT, "requirement", "需求便签", requirementCanvas);
        // 同项目另一工种的画布 —— 项目视图按画布取，不该被这条带出来
        long todoCanvas = canvas(PROJECT, TYPE, "待办墙");
        note(PROJECT, TYPE, "待办便签", todoCanvas);
        // 别的项目的便签，即便 id 相像也不该出现
        long foreignCanvas = canvas(OTHER_PROJECT, "requirement", "需求墙");
        note(OTHER_PROJECT, "requirement", "别人的便签", foreignCanvas);

        List<Map<String, Object>> rows = list(call("/project-notes", null,
                Map.of("canvas", String.valueOf(requirementCanvas)), PROJECT));

        assertEquals(1, rows.size(), "项目视图按画布聚合本项目任一工种的便签");
        assertEquals("需求便签", rows.get(0).get("content"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long canvas(long projectId, String workType, String name) {
        return db.insert("insert into pm_canvas (project_id, work_type, name, order_index, create_time, update_time)"
                + " values (?, ?, ?, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')", List.of(projectId, workType, name));
    }

    private static void note(long projectId, String workType, String content, Long canvasId) {
        long id = db.insert("insert into pm_note (project_id, work_type, content, create_time, update_time)"
                + " values (?, ?, ?, '2026-01-01 00:00:00', '2026-01-01 00:00:00')", List.of(projectId, workType, content));
        if (canvasId != null) {
            db.insert("insert into pm_note_canvas (note_id, canvas_id) values (?, ?)", List.of(id, canvasId));
        }
    }

    private static Object call(String pathSuffix, String workType, Map<String, String> params, long projectId) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", projectId);
        ctx.project = project;
        ctx.workType = workType;
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.path = "/api/v1/projects/p/" + (workType == null ? "project" : workType) + pathSuffix;
        request.params = new LinkedHashMap<>(params);
        ctx.request = request;
        return new NoteList().handle(ctx);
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
    private static List<Map<String, Object>> list(Object raw) {
        Object data = envelope(raw).get("data");
        assertTrue(data instanceof List, "成功时应回便签数组：" + raw);
        return (List<Map<String, Object>>) data;
    }
}
