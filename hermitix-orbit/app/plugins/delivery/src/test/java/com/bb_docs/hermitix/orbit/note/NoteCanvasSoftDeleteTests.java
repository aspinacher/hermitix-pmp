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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 便签墙（{@code note_canvas}）软删**释放唯一键**的语义（S-40 / S-164）。
 *
 * <p>缺陷：唯一键 {@code uk_note_canvas_name(user_id, name)} 不含 {@code is_deleted}，软删行继续占键 →
 * 「删过的名再也建不回来」，用户拿到的是泄漏库内部键名的 {@code 1007 Duplicate entry}。
 * 2026-10-31 容器实测复现，同时命中 {@code perf_pool} 与 {@code chaos_fault_template}（同一模式三处）。</p>
 *
 * <p>修法（S-40 已裁）：**唯一键加 {@code is_deleted} ＋ 软删时把唯一字段改名**
 * {@code name#deleted-<id>}——「查重只看未删」与「删两次不撞」同时成立。</p>
 *
 * @author aspinacher
 * @since 2026-10-31
 */
class NoteCanvasSoftDeleteTests {

    private static final long USER = 7L;
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("note.canvas.insert")) {
            SqlCatalog.loadText("note", Files.readString(
                    Path.of("app/plugins/delivery/sql/note/note.sql"), StandardCharsets.UTF_8));
            // 方言层：共通文件先、MySQL 方言文件后（同 key 覆盖）——与 PluginRuntime.loadSqlCatalog 同序；
            // 否则 note.deleted.insert 走 SQLite 口径的 insert or ignore，H2（MODE=MySQL）语法错。
            SqlCatalog.loadText("note", Files.readString(
                    Path.of("app/plugins/delivery/sql/note/note-mysql.sql"), StandardCharsets.UTF_8), true);
        }
        Path root = TestTemp.dir("note-canvas-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("note.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/delivery/db/migration/V202__note_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshScope() {
        db.execute("delete from note_canvas");
    }

    /** 以「当前用户」身份构造一个带路径 id 的请求上下文。 */
    private static ScriptContext ctx(String method, Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "tester");
        user.put("userId", USER);
        context.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return context;
    }

    private static long createCanvas(String name) {
        Object result = new NoteCanvasList().handle(ctx("POST", null,
                Map.of("name", name)));
        return ((Number) ((Map<?, ?>) ((Map<?, ?>) result).get("data")).get("id")).longValue();
    }

    private static long idOf(String name) {
        Map<String, Object> row = db.one("select id from note_canvas where name = ? and user_id = ?",
                List.of(name, USER));
        return row == null ? 0L : ((Number) row.get("id")).longValue();
    }

    /** 缺陷本体：软删后同名必须能再建（曾因唯一键不含 is_deleted 而必失败）。 */
    @Test
    void sameNameCanBeRecreatedAfterSoftDelete() {
        long first = createCanvas("日常");
        assertEquals(1, db.count("select count(*) from note_canvas where user_id = " + USER));

        Object deleted = new NoteCanvasDelete().handle(ctx("DELETE",
                Map.of("id", String.valueOf(first)), null));
        assertEquals(0, ((Number) ((Map<?, ?>) deleted).get("code")).intValue(), "删除应成功");

        long second = createCanvas("日常");
        assertTrue(second > 0 && second != first, "同名便签墙应能重建，且是新行");
        assertEquals(1, db.count("select count(*) from note_canvas where user_id = " + USER
                + " and is_deleted = 0"), "未删集合里应只有新建那条");
    }

    /** 软删必须**改名**——否则同一位用户删两次同名人仍会撞唯一键。 */
    @Test
    void softDeleteRenamesToTombstone() {
        long first = createCanvas("周报");
        new NoteCanvasDelete().handle(ctx("DELETE", Map.of("id", String.valueOf(first)), null));
        Map<String, Object> row = db.one("select name from note_canvas where id = ?", List.of(first));
        assertNotNull(row, "软删是保留行的（is_deleted=1），不是物理删除");
        assertEquals("周报#deleted-" + first, row.get("name"), "软删应改成 name#deleted-<id>");
        assertEquals(0, idOf("周报"), "原名应已释放");
    }

    /** 同一位用户**连删两次同名人**：靠改名保证不撞键。 */
    @Test
    void deletingSameNameTwiceDoesNotCollide() {
        long first = createCanvas("重复");
        new NoteCanvasDelete().handle(ctx("DELETE", Map.of("id", String.valueOf(first)), null));
        long second = createCanvas("重复");
        new NoteCanvasDelete().handle(ctx("DELETE", Map.of("id", String.valueOf(second)), null));

        assertEquals(0, db.count("select count(*) from note_canvas where user_id = " + USER
                + " and is_deleted = 0"), "两条都应已删");
        assertEquals("重复#deleted-" + first,
                db.one("select name from note_canvas where id = ?", List.of(first)).get("name"));
        assertEquals("重复#deleted-" + second,
                db.one("select name from note_canvas where id = ?", List.of(second)).get("name"));
    }

    /** 别人的便签墙不能删（行级归属仍在）。 */
    @Test
    void cannotDeleteOtherUsersCanvas() {
        long other = ((Number) db.insert(
                "insert into note_canvas (user_id, name, order_index, create_time, update_time, is_deleted)"
                        + " values (?, ?, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                List.of(999L, "别人的墙"))).longValue();
        Object result = new NoteCanvasDelete().handle(ctx("DELETE",
                Map.of("id", String.valueOf(other)), null));
        assertEquals(1004, ((Number) ((Map<?, ?>) result).get("code")).intValue(), "删不到即回 1004");
        assertEquals(0, ((Number) db.one("select is_deleted from note_canvas where id = ?",
                List.of(other)).get("is_deleted")).intValue(), "别人的墙不得被删");
    }
}
