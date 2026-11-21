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
 * 个人便签 CRUD / 软删恢复 / 清空 / 分组标签 / 坐标（{@link NoteCreate} / {@link NoteUpdate} /
 * {@link NoteDelete} / {@link NoteRestore} / {@link NoteList} / {@link NoteClear} / {@link NoteTag} /
 * {@link NoteBox}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉四件事：便签是**个人工具**——所有写操作都带 `user_id`，他人便签一动不了（1004）；
 * 删除是**软删 + 撤销条**（记进 `note_deleted`，恢复即删行；清空才物理删）；颜色只做**字符白名单**
 * （非白名单回落默认 yellow，便于前端调色板可配）；坐标缺省 `0,0,220×140`。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class NoteCrudTests {

    private static final long USER = 100L;
    private static final long OTHER = 200L;
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("note.exists")) {
            SqlCatalog.loadText("note", Files.readString(
                    Path.of("app/modules/delivery/sql/note/note.sql"), StandardCharsets.UTF_8));
            // 方言层：共通文件先、MySQL 方言文件后（同 key 覆盖）——与 PluginRuntime.loadSqlCatalog 同序；
            // 否则 note.deleted.insert 走 SQLite 口径的 insert or ignore，H2（MODE=MySQL）语法错。
            SqlCatalog.loadText("note", Files.readString(
                    Path.of("app/modules/delivery/sql/note/note-mysql.sql"), StandardCharsets.UTF_8), true);
        }
        Path root = TestTemp.dir("note-crud-test");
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
        db.execute("delete from note_tag");
        db.execute("delete from note_pos");
        db.execute("delete from note_note_canvas");
        db.execute("delete from note_canvas");
        db.execute("delete from note");
    }

    // ── 新建 ────────────────────────────────────────────────────────────

    @Test
    void createRequiresContentDefaultsColorAndPosition() {
        assertEquals(1001, code(new NoteCreate().handle(ctx(USER, "POST", null, null, Map.of()))), "空内容");
        assertEquals(1001, code(new NoteCreate().handle(ctx(USER, "POST", null, null, Map.of("content", "   ")))));

        long id = create(USER, "甲", null);
        assertEquals(USER, ((Number) field(id, "user_id")).longValue(), "归属本人");
        assertEquals("yellow", field(id, "color"), "缺省色");
        Map<String, Object> pos = pos(id);
        assertEquals(0.0, ((Number) pos.get("x")).doubleValue(), "坐标缺省 0");
        assertEquals(220.0, ((Number) pos.get("w")).doubleValue(), "宽缺省 220");
        assertEquals(140.0, ((Number) pos.get("h")).doubleValue(), "高缺省 140");
    }

    @Test
    void createColorWhitelistFallsBackAndStoresNumbers() {
        assertEquals("RED", field(create(USER, "甲", Map.of("color", "RED")), "color"), "合法 token 原样");
        assertEquals("yellow", field(create(USER, "乙", Map.of("color", "bad color!")), "color"), "带空格回落");
        assertEquals("yellow", field(create(USER, "丙",
                Map.of("color", "abcdefghijklmnopqrstuvwxy")), "color"), "超长回落");

        long id = create(USER, "丁", Map.of("x", 12.5, "y", 8, "w", 300, "h", 200));
        Map<String, Object> pos = pos(id);
        assertEquals(12.5, ((Number) pos.get("x")).doubleValue());
        assertEquals(8.0, ((Number) pos.get("y")).doubleValue());
        assertEquals(300.0, ((Number) pos.get("w")).doubleValue());
        assertEquals(200.0, ((Number) pos.get("h")).doubleValue());
    }

    // ── 更新 ────────────────────────────────────────────────────────────

    @Test
    void updateRequiresContentAndOwnership() {
        long mine = create(USER, "甲", null);
        long his = create(OTHER, "别人的", null);

        assertEquals(1001, code(update(mine, Map.of("content", "  "))), "空内容");
        assertEquals(1004, code(update(999999L, Map.of("content", "改"))), "不存在");
        assertEquals(1004, code(update(his, Map.of("content", "改"))), "他人便签改不动");

        assertEquals(true, data(update(mine, Map.of("content", "改后", "color", "GREEN"))).get("updated"));
        assertEquals("改后", field(mine, "content"));
        assertEquals("GREEN", field(mine, "color"));
    }

    // ── 软删 / 恢复 ──────────────────────────────────────────────────────

    @Test
    void deleteIsSoftAndRestorable() {
        long mine = create(USER, "甲", null);
        long his = create(OTHER, "别人的", null);

        assertEquals(1004, code(delete(his)), "他人便签删不动");
        assertEquals(1004, code(delete(999999L)));
        assertEquals(true, data(delete(mine)).get("deleted"));
        assertEquals(1, count("select count(*) as c from note_deleted where note_id = " + mine),
                "删除态记进扩展表");
        assertEquals(1, count("select count(*) as c from note where id = " + mine), "主表不物理删");
        assertEquals(0, list(USER).size(), "删除态不出现在列表");
        assertEquals(true, data(delete(mine)).get("deleted"), "重复删幂等");
        assertEquals(1, count("select count(*) as c from note_deleted where note_id = " + mine), "仍只有一行");

        assertEquals(1004, code(restore(his)), "他人便签恢复不动");
        assertEquals(true, data(restore(mine)).get("restored"));
        assertEquals(0, count("select count(*) as c from note_deleted where note_id = " + mine), "删除态清掉");
        assertEquals(1, list(USER).size(), "回到列表");
        assertEquals(1004, code(restore(mine)), "未处于删除态再恢复 → 1004");
    }

    // ── 列表 ────────────────────────────────────────────────────────────

    @Test
    void listIsMineWithDefaultsAndOrder() {
        long a = create(USER, "先", null);
        long b = create(USER, "后", null);
        create(OTHER, "别人的", null);

        List<Map<String, Object>> rows = list(USER);
        assertEquals(2, rows.size(), "只本人");
        assertEquals(b, ((Number) rows.get(0).get("id")).longValue(), "按 id 倒序");
        assertEquals(a, ((Number) rows.get(1).get("id")).longValue());
        Map<String, Object> row = rows.get(0);
        assertEquals("后", row.get("content"));
        assertEquals("", row.get("tag"), "未分组标签为空格串");
        assertEquals(220.0, ((Number) row.get("w")).doubleValue(), "坐标缺省在列表里补出");
        assertNull(row.get("canvasId"), "无归属 = 默认画布");
    }

    // ── 清空 ────────────────────────────────────────────────────────────

    @Test
    void clearPhysicallyRemovesAllOwnNotesAndExtensions() {
        long a = create(USER, "甲", null);
        long b = create(USER, "乙", null);
        create(OTHER, "别人的", null);
        tag(a, "重要");
        delete(b);
        box(a, Map.of("x", 5, "y", 6, "w", 100, "h", 50));

        assertEquals(2, data(clear(USER, null)).get("removed"), "连删除态一起清");
        assertEquals(0, count("select count(*) as c from note where user_id = " + USER), "本人便签清空");
        assertEquals(1, count("select count(*) as c from note where user_id = " + OTHER), "他人不动");
        assertEquals(0, count("select count(*) as c from note_pos where note_id = " + a), "坐标清");
        assertEquals(0, count("select count(*) as c from note_tag where note_id = " + a), "标签清");
        assertEquals(0, count("select count(*) as c from note_deleted where note_id = " + b), "删除态清");
    }

    // ── 标签 ────────────────────────────────────────────────────────────

    @Test
    void tagGroupsThenClearsAndTruncates() {
        long mine = create(USER, "甲", null);
        long his = create(OTHER, "别人的", null);

        assertEquals(1004, code(new NoteTag().handle(ctx(USER, "PUT", his, null, Map.of("tag", "x")))),
                "他人便签打不了标签");
        assertEquals(true, data(tag(mine, "重要")).get("tagged"));
        assertEquals("重要", list(USER).get(0).get("tag"));

        String longTag = "字".repeat(80);
        tag(mine, longTag);
        assertEquals(64, String.valueOf(list(USER).get(0).get("tag")).length(), "截到 64");

        tag(mine, "   ");
        assertEquals("", list(USER).get(0).get("tag"), "空白即回到未分组");
        assertEquals(0, count("select count(*) as c from note_tag where note_id = " + mine), "标签行删掉");
    }

    // ── 坐标 ────────────────────────────────────────────────────────────

    @Test
    void boxSavesPositionAndResetsMissingSizeToDefaults() {
        long mine = create(USER, "甲", Map.of("w", 300, "h", 200));

        assertEquals(1004, code(new NoteBox().handle(ctx(USER, "PUT", 999999L, null, Map.of()))));
        assertEquals(true, data(box(mine, Map.of("x", 10, "y", 20, "w", 50, "h", 60))).get("saved"));
        Map<String, Object> pos = pos(mine);
        assertEquals(10.0, ((Number) pos.get("x")).doubleValue());
        assertEquals(60.0, ((Number) pos.get("h")).doubleValue());

        // 只传 x：y 缺省 0、宽高回落默认（会覆盖已有尺寸——前端每次都会带上完整 box）
        box(mine, Map.of("x", 99));
        pos = pos(mine);
        assertEquals(99.0, ((Number) pos.get("x")).doubleValue());
        assertEquals(0.0, ((Number) pos.get("y")).doubleValue());
        assertEquals(220.0, ((Number) pos.get("w")).doubleValue(), "缺省宽覆盖原尺寸");
        assertEquals(1, count("select count(*) as c from note_pos where note_id = " + mine), "只有一行");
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

    private static long create(long userId, String content, Map<String, Object> extra) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("content", content);
        if (extra != null) {
            body.putAll(extra);
        }
        return ((Number) data(new NoteCreate().handle(ctx(userId, "POST", null, null, body))).get("id")).longValue();
    }

    private static Object update(long id, Map<String, Object> body) {
        return new NoteUpdate().handle(ctx(USER, "PUT", id, null, body));
    }

    private static Object delete(long id) {
        return new NoteDelete().handle(ctx(USER, "DELETE", id, null, null));
    }

    private static Object restore(long id) {
        return new NoteRestore().handle(ctx(USER, "POST", id, null, null));
    }

    private static Object tag(long id, String tag) {
        return new NoteTag().handle(ctx(USER, "PUT", id, null, Map.of("tag", tag)));
    }

    private static Object box(long id, Map<String, Object> body) {
        return new NoteBox().handle(ctx(USER, "PUT", id, null, body));
    }

    private static Object clear(long userId, String canvas) {
        Map<String, String> params = new LinkedHashMap<>();
        if (canvas != null) {
            params.put("canvas", canvas);
        }
        return new NoteClear().handle(ctx(userId, "DELETE", null, params, null));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(long userId) {
        Object raw = new NoteList().handle(ctx(userId, "GET", null, null, null));
        return (List<Map<String, Object>>) ((Map<String, Object>) raw).get("data");
    }

    private static Map<String, Object> pos(long noteId) {
        return db.one("select x, y, w, h from note_pos where note_id = ?", List.of(noteId));
    }

    private static Object field(long id, String column) {
        return db.one("select " + column + " from note where id = ?", List.of(id)).get(column);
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
