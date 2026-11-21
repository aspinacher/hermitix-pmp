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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 个人便签批量删除（{@link NoteBatchDelete}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉「只删自己的」这条越权线：**他人的便签删不动**（计数不含它们、也不落删除记录），数字串 id 也认，
 * 空名单（或全是非数字）即 1001。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class NoteBatchDeleteTests {

    private static final long USER = 100L;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("note.exists")) {
            SqlCatalog.loadText("note", Files.readString(
                    Path.of("app/plugins/delivery/sql/note/note.sql"), StandardCharsets.UTF_8));
            // 方言层：共通文件先、MySQL 方言文件后（同 key 覆盖）——与 PluginRuntime.loadSqlCatalog 同序；
            // 否则 note.deleted.insert 走 SQLite 口径的 insert or ignore，H2（MODE=MySQL）语法错。
            SqlCatalog.loadText("note", Files.readString(
                    Path.of("app/plugins/delivery/sql/note/note-mysql.sql"), StandardCharsets.UTF_8), true);
        }
        Path root = TestTemp.dir("note-batch-test");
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
    void clean() {
        db.execute("delete from note_deleted");
        db.execute("delete from note");
    }

    @Test
    void rejectsEmptySelection() {
        assertEquals(1001, code(call(List.of())), "空名单");
        assertEquals(1001, code(call(List.of("abc"))), "全是非数字");
        Map<String, Object> noIds = new LinkedHashMap<>();
        assertEquals(1001, code(callRaw(noIds)), "缺 ids");
    }

    @Test
    void deletesOnlyOwnNotes() {
        long mine1 = addNote(USER);
        long mine2 = addNote(USER);
        long theirs = addNote(999L);

        assertEquals(2, ((Number) data(call(List.of(mine1, mine2, theirs))).get("deleted")).intValue(),
                "他人的不计入");
        assertEquals(1, ((Number) db.one("select count(1) as c from note_deleted where note_id = ?",
                List.of(mine1)).get("c")).intValue());
        assertEquals(1, ((Number) db.one("select count(1) as c from note_deleted where note_id = ?",
                List.of(mine2)).get("c")).intValue());
        assertNull(db.one("select note_id from note_deleted where note_id = ?", List.of(theirs)),
                "他人便签不落删除记录");
    }

    @Test
    void acceptsNumericStringIds() {
        long mine = addNote(USER);
        List<Object> ids = new ArrayList<>();
        ids.add(String.valueOf(mine));

        assertEquals(1, ((Number) data(call(ids)).get("deleted")).intValue(), "数字串 id 也认");
        assertEquals(1, ((Number) db.one("select count(1) as c from note_deleted where note_id = ?",
                List.of(mine)).get("c")).intValue());
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long addNote(long userId) {
        return db.insert("insert into note (user_id, content, create_time, update_time)"
                + " values (?, '内容', '2026-11-05T00:00:00', '2026-11-05T00:00:00')", List.of(userId));
    }

    private static Object call(List<?> ids) {
        return callRaw(Map.of("ids", ids));
    }

    private static Object callRaw(Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", USER);
        ctx.user = user;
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
