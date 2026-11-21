package com.bb_docs.hermitix.orbit.note;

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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 个人便签墙（画布）{@link NoteCanvasList} / {@link NoteCanvasDelete}，及其与便签归属
 * （{@link NoteList} / {@link NoteClear} 的 `canvas` 参数）的联动：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉四件事：画布名**同一人内唯一**（他人可重名）；软删时**把名字改名**（唯一键含 is_deleted，
 * 否则删过的名字再也建不回来）；删画布**把画布里的便签一并物理删除**，默认画布的便签不受影响；
 * 便签的归属只在 canvasId 是**本人已有画布**时才记录，否则落默认画布。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class NoteCanvasTests {

    private static final long USER = 100L;
    private static final long OTHER = 200L;
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("note.canvas.list")) {
            SqlCatalog.loadText("note", Files.readString(
                    Path.of("app/modules/delivery/sql/note/note.sql"), StandardCharsets.UTF_8));
            // 方言层：共通文件先、MySQL 方言文件后（同 key 覆盖）——与 PluginRuntime.loadSqlCatalog 同序；
            // 否则 note.deleted.insert 走 SQLite 口径的 insert or ignore，H2（MODE=MySQL）语法错。
            SqlCatalog.loadText("note", Files.readString(
                    Path.of("app/modules/delivery/sql/note/note-mysql.sql"), StandardCharsets.UTF_8), true);
        }
        Path root = TestTemp.dir("note-canvas-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("note.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/delivery/db/migration/V202__note_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from note_deleted");
        db.execute("delete from note_pos");
        db.execute("delete from note_note_canvas");
        db.execute("delete from note_canvas");
        db.execute("delete from note");
    }

    @Test
    void canvasCreateRequiresNameUniquePerUser() {
        assertEquals(1001, code(createCanvasRaw(USER, "  ")), "空名");
        long id = createCanvas(USER, "墙一");
        assertEquals(1001, code(createCanvasRaw(USER, "墙一")), "同一人重名");
        assertTrue(createCanvas(OTHER, "墙一") > 0, "他人可重名");

        createNote(USER, "墙里", id);
        createNote(USER, "墙里·删", id);
        deleteNote(lastNoteId());
        createNote(USER, "默认画布", null);

        List<Map<String, Object>> rows = listCanvas(USER);
        assertEquals(1, rows.size(), "只本人画布");
        assertEquals("墙一", rows.get(0).get("name"));
        assertEquals(1, ((Number) rows.get(0).get("noteCount")).intValue(), "删除态不算进 noteCount");
        assertTrue(rows.get(0).containsKey("orderIndex"));
    }

    @Test
    void canvasRenameRulesAndMissing() {
        long a = createCanvas(USER, "墙一");
        createCanvas(USER, "墙二");

        assertEquals(1004, code(renameCanvas(999999L, "改名")), "不存在");
        assertEquals(1001, code(renameCanvas(a, "  ")), "空名");
        assertEquals(1001, code(renameCanvas(a, "墙二")), "重名");
        assertEquals(a, ((Number) data(renameCanvas(a, "墙一改")).get("id")).longValue(), "改成自己的名放行");
        assertEquals("墙一改", db.one("select name from note_canvas where id = ?", List.of(a)).get("name"));
    }

    @Test
    void canvasDeleteRemovesItsNotesAndFreesName() {
        long c1 = createCanvas(USER, "墙一");
        long c2 = createCanvas(USER, "墙二");
        long inC1 = createNote(USER, "墙一里的", c1);
        long inC2 = createNote(USER, "墙二里的", c2);
        long def = createNote(USER, "默认画布里的", null);

        assertEquals(1004, code(deleteCanvas(999999L)));
        assertEquals(true, data(deleteCanvas(c1)).get("deleted"));
        assertEquals(1, intField("note_canvas", "is_deleted", c1), "画布软删");
        assertTrue(String.valueOf(db.one("select name from note_canvas where id = ?", List.of(c1)).get("name"))
                .contains("#deleted-"), "软删改名让位");
        assertEquals(0, count("select count(*) as c from note where id = " + inC1), "墙里的便签一并删");
        assertEquals(0, count("select count(*) as c from note_note_canvas where note_id = " + inC1), "归属清掉");
        assertEquals(1, count("select count(*) as c from note where id = " + def), "默认画布便签不受影响");
        assertEquals(1, count("select count(*) as c from note where id = " + inC2), "别的墙也不受影响");

        assertTrue(createCanvas(USER, "墙一") > 0, "删过的名字可以再建（软删已改名）");
    }

    @Test
    void listAndClearScopedByCanvas() {
        long c = createCanvas(USER, "墙一");
        long inC1 = createNote(USER, "墙里甲", c);
        long inC2 = createNote(USER, "墙里乙", c);
        long def = createNote(USER, "默认", null);

        List<Map<String, Object>> scoped = listNotes(USER, String.valueOf(c));
        assertEquals(2, scoped.size(), "只该画布");
        assertEquals(c, ((Number) scoped.get(0).get("canvasId")).longValue(), "带出归属画布");
        List<Map<String, Object>> dflt = listNotes(USER, null);
        assertEquals(1, dflt.size(), "不带参数=默认画布");
        assertEquals(def, ((Number) dflt.get(0).get("id")).longValue());

        assertEquals(2, data(clear(USER, String.valueOf(c))).get("removed"), "只清该画布");
        assertEquals(0, count("select count(*) as c from note where id = " + inC1));
        assertEquals(0, count("select count(*) as c from note where id = " + inC2));
        assertEquals(1, count("select count(*) as c from note where id = " + def), "默认画布的留着");
    }

    @Test
    void noteFallsBackToDefaultCanvasWhenTargetInvalid() {
        long his = createCanvas(OTHER, "别人的墙");
        createNote(USER, "指向他人画布", his);

        assertEquals(1, listNotes(USER, null).size(), "非法 canvasId → 落默认画布");
        assertNull(listNotes(USER, null).get(0).get("canvasId"));
        assertEquals(0, count("select count(*) as c from note_note_canvas"), "不写归属");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static ScriptContext ctx(long userId, String method, Long id, Map<String, String> params,
                                     Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", userId);
        user.put("username", userId == USER ? "alice" : "bob");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        Map<String, String> pathVars = new LinkedHashMap<>();
        if (id != null) {
            pathVars.put("id", String.valueOf(id));
        }
        request.pathVars = pathVars;
        request.params = params == null ? new LinkedHashMap<>() : new LinkedHashMap<>(params);
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
    }

    private static long createCanvas(long userId, String name) {
        return ((Number) data(createCanvasRaw(userId, name)).get("id")).longValue();
    }

    private static Object createCanvasRaw(long userId, String name) {
        return new NoteCanvasList().handle(ctx(userId, "POST", null, null, Map.of("name", name)));
    }

    private static Object renameCanvas(long id, String name) {
        return new NoteCanvasDelete().handle(ctx(USER, "PUT", id, null, Map.of("name", name)));
    }

    private static Object deleteCanvas(long id) {
        return new NoteCanvasDelete().handle(ctx(USER, "DELETE", id, null, null));
    }

    private static long createNote(long userId, String content, Long canvasId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("content", content);
        if (canvasId != null) {
            body.put("canvasId", canvasId);
        }
        Object raw = new NoteCreate().handle(ctx(userId, "POST", null, null, body));
        return ((Number) data(raw).get("id")).longValue();
    }

    private static void deleteNote(long id) {
        new NoteDelete().handle(ctx(USER, "DELETE", id, null, null));
    }

    private static long lastNoteId() {
        return ((Number) db.one("select max(id) as m from note").get("m")).longValue();
    }

    private static Object clear(long userId, String canvas) {
        Map<String, String> params = new LinkedHashMap<>();
        if (canvas != null) {
            params.put("canvas", canvas);
        }
        return new NoteClear().handle(ctx(userId, "DELETE", null, params, null));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listCanvas(long userId) {
        Object raw = new NoteCanvasList().handle(ctx(userId, "GET", null, null, null));
        return (List<Map<String, Object>>) ((Map<String, Object>) raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listNotes(long userId, String canvas) {
        Map<String, String> params = new LinkedHashMap<>();
        if (canvas != null) {
            params.put("canvas", canvas);
        }
        Object raw = new NoteList().handle(ctx(userId, "GET", null, params, null));
        return (List<Map<String, Object>>) ((Map<String, Object>) raw).get("data");
    }

    private static int intField(String table, String column, long id) {
        return ((Number) db.one("select " + column + " from " + table + " where id = ?", List.of(id))
                .get(column)).intValue();
    }

    private static int count(String sql) {
        return ((Number) db.one(sql).get("c")).intValue();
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
