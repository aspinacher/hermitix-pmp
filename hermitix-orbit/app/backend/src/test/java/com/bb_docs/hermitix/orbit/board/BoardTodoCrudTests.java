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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 看板卡片主流程（{@link TodoCreate} / {@link TodoList} / {@link TodoUpdate} / {@link TodoMove} /
 * {@link TodoArchive} / {@link TodoDelete}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉五件事：卡片必须落在**本项目 × 工作类型**的阶段下（否则 1004）；rank 缺省排到阶段末尾（末值 +1024）；
 * 列表**分页 + 过滤**且默认不含归档卡；编辑 / 移动带 **version 乐观并发**（不符 → 1005）、字段整体替换；
 * 移动落 Done 阶段记 doneAt、**仅跨阶段**才记活动；归档可恢复、删除是软删。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class BoardTodoCrudTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "dev";
    private static Database database;
    private static DataAccess db;
    private static long todoLane;
    private static long doneLane;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.todo.insert")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("board-todo-crud-test");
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
    void reset() {
        db.execute("delete from pm_todo_activity");
        db.execute("delete from pm_todo_comment");
        db.execute("delete from pm_todo_worklog");
        db.execute("delete from pm_todo");
        db.execute("delete from pm_lane");
        todoLane = insertLane("待办", 0, 0);
        doneLane = insertLane("完成", 1, 1);
    }

    @Test
    void createValidatesTitleAndLaneAndRanksToEnd() {
        assertEquals(1001, code(new TodoCreate().handle(ctx("alice", TYPE, "POST", null, null, body(null, todoLane)))),
                "空标题");
        assertEquals(1004, code(new TodoCreate().handle(ctx("alice", TYPE, "POST", null, null, body("卡", 999999L)))),
                "阶段不存在");
        assertEquals(1004, code(new TodoCreate().handle(ctx("alice", "api", "POST", null, null, body("卡", todoLane)))),
                "别的工作类型的阶段");

        Map<String, Object> r1 = data(new TodoCreate().handle(
                ctx("alice", TYPE, "POST", null, null, body("甲", todoLane))));
        long id1 = ((Number) r1.get("id")).longValue();
        assertEquals("PAY-" + id1, r1.get("key"), "key = slug 大写 + '-' + id");
        assertEquals(todoLane, ((Number) r1.get("laneId")).longValue());
        assertEquals(1024d, ((Number) r1.get("rank")).doubleValue(), 1e-9, "空阶段首卡 rank 1024");
        assertEquals(1, ((Number) r1.get("version")).intValue());
        assertEquals("MEDIUM", field(id1, "priority"), "缺省优先级");
        assertEquals("alice", field(id1, "reporter"));
        assertEquals(1, activityCount(id1, "CREATED"));

        Map<String, Object> r2 = data(new TodoCreate().handle(
                ctx("alice", TYPE, "POST", null, null, body("乙", todoLane))));
        assertEquals(2048d, ((Number) r2.get("rank")).doubleValue(), 1e-9, "排到末尾 = 末值 +1024");

        Map<String, Object> explicit = body("丙", todoLane);
        explicit.put("rank", 5);
        assertEquals(5d, ((Number) data(new TodoCreate().handle(
                ctx("alice", TYPE, "POST", null, null, explicit))).get("rank")).doubleValue(), 1e-9, "显式 rank 生效");
    }

    @Test
    void listPagesFiltersAndShapes() {
        long a = createCard("登录联调", todoLane);
        long b = createCard("风控联调", todoLane);
        createCard("发布", doneLane);
        new TodoArchive().handle(ctx("alice", TYPE, "PATCH", b, null, Map.of("archived", true)));

        Map<String, Object> page = data(new TodoList().handle(ctx("alice", TYPE, "GET", null, null, null)));
        assertEquals(2, ((Number) page.get("total")).intValue(), "归档的不算");
        assertEquals(20, ((Number) page.get("pageSize")).intValue(), "缺省每页 20");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("list");
        assertEquals(2, rows.size());
        for (Map<String, Object> row : rows) {
            assertTrue(row.containsKey("key"), "行带 key");
            assertTrue(row.get("tags") instanceof List, "行 tags 转成数组");
        }
        assertEquals("PAY-" + rows.get(0).get("id"), rows.get(0).get("key"));

        Map<String, String> laneFilter = new LinkedHashMap<>();
        laneFilter.put("laneId", String.valueOf(todoLane));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> inLane = (List<Map<String, Object>>) data(new TodoList().handle(
                ctx("alice", TYPE, "GET", null, laneFilter, null))).get("list");
        assertEquals(1, inLane.size(), "该阶段只剩未归档的甲");
        assertEquals(a, ((Number) inLane.get(0).get("id")).longValue());

        Map<String, String> keyword = new LinkedHashMap<>();
        keyword.put("keyword", "发布");
        assertEquals(1, ((Number) data(new TodoList().handle(
                ctx("alice", TYPE, "GET", null, keyword, null))).get("total")).intValue(), "标题模糊");

        Map<String, String> paged = new LinkedHashMap<>();
        paged.put("pageSize", "1");
        Map<String, Object> one = data(new TodoList().handle(ctx("alice", TYPE, "GET", null, paged, null)));
        assertEquals(1, ((List<?>) one.get("list")).size());
        assertEquals(2, ((Number) one.get("total")).intValue(), "total 不受分页影响");

        assertEquals(0, ((Number) data(new TodoList().handle(
                ctx("alice", "api", "GET", null, null, null))).get("total")).intValue(), "别的工作类型看不到");
    }

    @Test
    void updateReplacesFieldsAndChecksVersion() {
        long id = createCard("甲", todoLane);
        assertEquals(1004, code(new TodoUpdate().handle(ctx("alice", TYPE, "PUT", 999999L, null, body("x", null)))));
        assertEquals(1001, code(new TodoUpdate().handle(ctx("alice", TYPE, "PUT", id, null, body("  ", null)))),
                "空标题");
        Map<String, Object> stale = editBody("改");
        stale.put("version", 99);
        assertEquals(1005, code(new TodoUpdate().handle(ctx("alice", TYPE, "PUT", id, null, stale))), "版本不符");

        Map<String, Object> ok = editBody("甲改");
        ok.put("version", 1);
        ok.put("priority", "HIGH");
        ok.put("assignee", "bob");
        ok.put("tags", List.of("后端", "慢"));
        ok.put("description", "详细");
        Map<String, Object> r = data(new TodoUpdate().handle(ctx("alice", TYPE, "PUT", id, null, ok)));
        assertEquals(id, ((Number) r.get("id")).longValue());
        assertEquals(2, ((Number) r.get("version")).intValue(), "version +1");
        assertEquals("甲改", field(id, "title"));
        assertEquals("HIGH", field(id, "priority"));
        assertEquals("bob", field(id, "assignee"));
        assertEquals("后端,慢", field(id, "tags"), "标签数组落成逗号串");
        assertEquals("详细", field(id, "description"));
        assertEquals(1, activityCount(id, "UPDATED"));

        new TodoUpdate().handle(ctx("alice", TYPE, "PUT", id, null, editBody("只剩标题")));
        assertNull(field(id, "description"), "整体替换：省略的字段被清空");
        assertNull(field(id, "assignee"));
        assertNull(field(id, "tags"));
    }

    @Test
    void moveChecksVersionDoneAtAndLogsCrossLaneOnly() {
        long id = createCard("甲", todoLane);
        assertEquals(1004, code(new TodoMove().handle(
                ctx("alice", TYPE, "PATCH", 999999L, null, moveBody(todoLane, 1)))));
        assertEquals(1005, code(new TodoMove().handle(
                ctx("alice", TYPE, "PATCH", id, null, moveBody(todoLane, 99)))), "版本不符");
        assertEquals(1004, code(new TodoMove().handle(
                ctx("alice", TYPE, "PATCH", id, null, moveBody(999999L, 1)))), "阶段不存在");

        Map<String, Object> same = data(new TodoMove().handle(
                ctx("alice", TYPE, "PATCH", id, null, moveBody(todoLane, 1))));
        assertNull(same.get("doneAt"), "同阶段不记 doneAt");
        assertEquals(2, ((Number) same.get("version")).intValue());
        assertEquals(0, activityCount(id, "MOVED"), "同阶段只排序：不记活动");

        Map<String, Object> moved = data(new TodoMove().handle(
                ctx("alice", TYPE, "PATCH", id, null, moveBody(doneLane, 2))));
        assertNotNull(moved.get("doneAt"), "落 Done 记 doneAt");
        assertEquals(doneLane, ((Number) moved.get("laneId")).longValue());
        assertEquals(1, activityCount(id, "MOVED"));
        assertTrue(String.valueOf(activityDetail(id, "MOVED")).contains("完成"), "活动写明去向");

        Map<String, Object> back = data(new TodoMove().handle(
                ctx("alice", TYPE, "PATCH", id, null, moveBody(todoLane, 3))));
        assertNull(back.get("doneAt"), "离开 Done 清空 doneAt");
    }

    @Test
    void archiveDefaultsTrueAndRestores() {
        long id = createCard("甲", todoLane);
        assertEquals(1004, code(new TodoArchive().handle(ctx("alice", TYPE, "PATCH", 999999L, null, null))));

        Map<String, Object> a = data(new TodoArchive().handle(ctx("alice", TYPE, "PATCH", id, null, null)));
        assertEquals(true, a.get("archived"), "缺省归档");
        assertEquals(1, intField(id, "archived"));
        assertEquals(0, listTotal(), "归档后不在列表");

        Map<String, Object> r = data(new TodoArchive().handle(
                ctx("alice", TYPE, "PATCH", id, null, Map.of("archived", false))));
        assertEquals(false, r.get("archived"));
        assertEquals(0, intField(id, "archived"));
        assertEquals(1, listTotal(), "恢复后回到列表");
    }

    @Test
    void deleteIsSoftAndScopedByWorkType() {
        long id = createCard("甲", todoLane);
        assertEquals(1004, code(new TodoDelete().handle(ctx("alice", TYPE, "DELETE", 999999L, null, null))));
        assertEquals(1004, code(new TodoDelete().handle(ctx("alice", "api", "DELETE", id, null, null))),
                "别的工作类型删不动");

        assertEquals(true, data(new TodoDelete().handle(ctx("alice", TYPE, "DELETE", id, null, null))).get("deleted"));
        assertEquals(1, intField(id, "is_deleted"), "软删");
        assertEquals(0, listTotal(), "列表里也没了");
        assertEquals(1004, code(new TodoDelete().handle(ctx("alice", TYPE, "DELETE", id, null, null))), "删后再删 → 1004");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long insertLane(String name, int done, int order) {
        return db.insert("insert into pm_lane (project_id, work_type, name, is_done, order_index, color,"
                        + " create_time, update_time) values (?, ?, ?, ?, ?, '#888', '2026-01-01 00:00:00',"
                        + " '2026-01-01 00:00:00')",
                Arrays.asList(PROJECT, TYPE, name, done, order));
    }

    private static long createCard(String title, long laneId) {
        return ((Number) data(new TodoCreate().handle(
                ctx("alice", TYPE, "POST", null, null, body(title, laneId)))).get("id")).longValue();
    }

    private static Map<String, Object> body(String title, Long laneId) {
        Map<String, Object> b = new LinkedHashMap<>();
        if (title != null) {
            b.put("title", title);
        }
        if (laneId != null) {
            b.put("laneId", laneId);
        }
        return b;
    }

    private static Map<String, Object> editBody(String title) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("title", title);
        return b;
    }

    private static Map<String, Object> moveBody(long laneId, long version) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("laneId", laneId);
        b.put("version", version);
        return b;
    }

    private static int listTotal() {
        return ((Number) data(new TodoList().handle(ctx("alice", TYPE, "GET", null, null, null))).get("total"))
                .intValue();
    }

    private static Object field(long id, String column) {
        return db.one("select " + column + " from pm_todo where id = ?", List.of(id)).get(column);
    }

    private static int intField(long id, String column) {
        return ((Number) field(id, column)).intValue();
    }

    private static int activityCount(long todoId, String kind) {
        return ((Number) db.one("select count(*) as c from pm_todo_activity where todo_id = ? and kind = ?",
                Arrays.asList(todoId, kind)).get("c")).intValue();
    }

    private static Object activityDetail(long todoId, String kind) {
        return db.one("select detail from pm_todo_activity where todo_id = ? and kind = ? order by id desc limit 1",
                Arrays.asList(todoId, kind)).get("detail");
    }

    private static ScriptContext ctx(String user, String workType, String method, Long id,
                                     Map<String, String> params, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        project.put("slug", "pay");
        ctx.project = project;
        ctx.workType = workType;
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("username", user);
        u.put("userId", 7L);
        ctx.user = u;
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
