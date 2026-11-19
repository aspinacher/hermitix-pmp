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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 卡片协作（{@link TodoCommentList} / {@link TodoCommentItem} / {@link TodoWorklogList} /
 * {@link TodoWorklogItem} / {@link TodoActivity}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉五件事：评论 / 工时都挂在**存在且属于本项目 × 工作类型**的卡片下（否则 1004）；
 * 评论从正文抽 `@用户名`（去重保序）；`board.mention` 的载荷**带足作用域**（`projectId`/`workType`）；
 * **工时合计由服务端算**、缺省工作日期为当天；
 * 评论 / 工时只有**作者本人**能删（他人 1003），且都是软删；活动流按时间**倒序**。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class BoardTodoCollabTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "dev";
    private static final List<Map<String, Object>> mentions = new ArrayList<>();
    private static Database database;
    private static DataAccess db;
    private static long todoLane;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.todo.insert")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("board-todo-collab-test");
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
        mentions.clear();
        db.execute("delete from pm_todo_activity");
        db.execute("delete from pm_todo_comment");
        db.execute("delete from pm_todo_worklog");
        db.execute("delete from pm_todo");
        db.execute("delete from pm_lane");
        todoLane = db.insert("insert into pm_lane (project_id, work_type, name, is_done, order_index,"
                        + " create_time, update_time) values (?, ?, '待办', 0, 0,"
                        + " '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                Arrays.asList(PROJECT, TYPE));
    }

    @Test
    void commentPostValidatesContentAndExtractsMentions() {
        long id = createCard("甲");
        assertEquals(1004, code(new TodoCommentList().handle(ctx("alice", TYPE, "GET", 999999L, null))),
                "卡片不存在");
        assertEquals(1004, code(postComment("alice", 999999L, "hi")));
        assertEquals(1001, code(postComment("alice", id, "   ")), "空内容");

        Map<String, Object> r = data(postComment("alice", id, "@bob @alice @bob 看下"));
        long commentId = ((Number) r.get("id")).longValue();
        @SuppressWarnings("unchecked")
        List<String> mentions = (List<String>) r.get("mentions");
        assertEquals(List.of("bob", "alice"), mentions, "@提及去重保序");
        assertEquals("alice", db.one("select author from pm_todo_comment where id = ?", List.of(commentId))
                .get("author"));
        assertEquals(1, activityCount(id, "COMMENTED"));

        Map<String, Object> none = data(postComment("alice", id, "普通评论"));
        assertTrue(((List<?>) none.get("mentions")).isEmpty(), "无 @ → 空名单");

        List<Map<String, Object>> rows = commentList(id);
        assertEquals(2, rows.size());
        assertEquals(commentId, ((Number) rows.get(0).get("id")).longValue(), "按 id 升序");
    }

    @Test
    void commentDeleteOnlyByAuthor() {
        long id = createCard("甲");
        long c = ((Number) data(postComment("alice", id, "hi")).get("id")).longValue();

        assertEquals(1004, code(deleteComment("alice", id, 999999L)), "评论不存在");
        assertEquals(1003, code(deleteComment("bob", id, c)), "只能删自己的");
        assertEquals(1004, code(deleteComment("alice", id + 999, c)), "卡片不对 → 评论查不到");

        assertEquals(1, data(deleteComment("alice", id, c)).get("deleted"));
        assertEquals(1, intField("pm_todo_comment", c, "is_deleted"), "软删");
        assertTrue(commentList(id).isEmpty());
        assertEquals(1004, code(deleteComment("alice", id, c)), "删后再删 → 1004");
    }

    @Test
    void worklogPostValidatesHoursDefaultsDateAndSums() {
        long id = createCard("甲");
        assertEquals(1004, code(new TodoWorklogList().handle(ctx("alice", TYPE, "GET", 999999L, null))));
        assertEquals(1001, code(postWorklog("alice", id, Map.of("hours", 0))), "非正数");
        assertEquals(1001, code(postWorklog("alice", id, Map.of("note", "x"))), "缺工时");

        long w1 = ((Number) data(postWorklog("alice", id, Map.of("hours", 2, "note", "调试"))).get("id")).longValue();
        assertEquals(2.0, ((Number) db.one("select hours from pm_todo_worklog where id = ?", List.of(w1))
                .get("hours")).doubleValue(), 1e-9);
        String date = String.valueOf(db.one("select work_date as d from pm_todo_worklog where id = ?", List.of(w1))
                .get("d"));
        assertEquals(10, date.length(), "缺省工作日期为当天（yyyy-MM-dd）");
        assertEquals(1, activityCount(id, "WORKLOG"));

        postWorklog("alice", id, Map.of("hours", 1.5, "workDate", "2026-02-02"));
        Map<String, Object> sum = data(new TodoWorklogList().handle(ctx("alice", TYPE, "GET", id, null)));
        assertEquals(3.5, ((Number) sum.get("totalHours")).doubleValue(), 1e-9, "合计由服务端算");
        assertEquals(2, ((List<?>) sum.get("items")).size());
    }

    @Test
    void worklogDeleteOnlyByAuthor() {
        long id = createCard("甲");
        long w = ((Number) data(postWorklog("alice", id, Map.of("hours", 1))).get("id")).longValue();

        assertEquals(1004, code(deleteWorklog("alice", id, 999999L)));
        assertEquals(1003, code(deleteWorklog("bob", id, w)));

        assertEquals(1, data(deleteWorklog("alice", id, w)).get("deleted"));
        assertEquals(1, intField("pm_todo_worklog", w, "is_deleted"), "软删");
        Map<String, Object> sum = data(new TodoWorklogList().handle(ctx("alice", TYPE, "GET", id, null)));
        assertEquals(0.0, ((Number) sum.get("totalHours")).doubleValue(), 1e-9, "删后不计入合计");
        assertEquals(1004, code(deleteWorklog("alice", id, w)), "删后再删 → 1004");
    }

    @Test
    void activityListsDescendingAndScoped() {
        long id = createCard("甲");
        postComment("alice", id, "hi");
        assertEquals(1004, code(new TodoActivity().handle(ctx("alice", TYPE, "GET", 999999L, null))));

        List<Map<String, Object>> acts = activityList(id);
        assertEquals(2, acts.size(), "CREATED + COMMENTED");
        assertEquals("COMMENTED", acts.get(0).get("kind"), "倒序：最新在前");
        assertEquals("CREATED", acts.get(1).get("kind"));
        assertEquals("alice", acts.get(0).get("operator"));
        assertTrue(acts.get(0).containsKey("createTime"));
    }

    @Test
    void mentionEventCarriesScopeAndCard() {
        long id = createCard("甲");
        postComment("alice", id, "@bob @carol 看一下");

        assertEquals(1, mentions.size(), "有 @ 才广播，且只广播一条");
        Map<String, Object> payload = mentions.get(0);
        assertEquals(PROJECT, ((Number) payload.get("projectId")).longValue(),
                "作用域必须带够：外发按它过滤，缺了会跨项目群发（S-88 §2.3 点名的缺口）");
        assertEquals(TYPE, payload.get("workType"));
        assertEquals(id, ((Number) payload.get("todoId")).longValue());
        assertEquals(List.of("bob", "carol"), payload.get("mentions"));
        assertEquals("PAY-" + id, payload.get("key"));
        assertEquals("alice", payload.get("from"));

        postComment("alice", id, "普通评论");
        assertEquals(1, mentions.size(), "无 @ 不广播");
    }

    @Test
    void mentionExtractionCoversHyphenatedUsernames() {
        // 用户名只校非空与唯一（见 UserCreate），故 @提及 的词法至少要认连字符与点，否则被 @ 的人收不到
        assertEquals(List.of("it-user"), TodoCommentList.extractMentions("看一下 @it-user"));
        assertEquals(List.of("bob", "a.b-c"), TodoCommentList.extractMentions("@bob @a.b-c 谢谢"));
    }

    @Test
    void mentionExtractionIgnoresEmailLikeText() {
        // 定界＝`@` 前一字符不是词字符：邮箱里 `@` 前必是词字符，不该抽成提及（§2.2「避免邮件地址误伤」）
        assertEquals(List.of(), TodoCommentList.extractMentions("发我邮箱 a@b.com 就好"));
        assertEquals(List.of("bob"), TodoCommentList.extractMentions("抄送 bob@corp.cn 给 @bob"),
                "邮箱里那段不算，真提及算");
        assertEquals(List.of("a"), TodoCommentList.extractMentions("@a@b"),
                "前一个 @ 后面的名字抽得出，`@b` 因前有词字符不算");
    }

    @Test
    void mentionExtractionSelfBoundariesAroundPunctuation() {
        // 「行首或空格后」的字面写法会误伤中文标点后的提及，故按词字符定界（S-207）
        assertEquals(List.of("bob", "carol"), TodoCommentList.extractMentions("好，@bob 和 @carol"));
        assertEquals(List.of("bob"), TodoCommentList.extractMentions("看下（@bob）"));
        assertEquals(List.of("bob", "carol"), TodoCommentList.extractMentions("@bob\n@carol"),
                "换行后的行首也算");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long createCard(String title) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("laneId", todoLane);
        return ((Number) data(new TodoCreate().handle(
                ctx("alice", TYPE, "POST", null, body))).get("id")).longValue();
    }

    private static Object postComment(String user, long todoId, String content) {
        return new TodoCommentList().handle(ctx(user, TYPE, "POST", todoId, Map.of("content", content)));
    }

    private static Object deleteComment(String user, long todoId, long commentId) {
        return new TodoCommentItem().handle(ctx(user, TYPE, "DELETE", todoId, "commentId", commentId, null));
    }

    private static Object postWorklog(String user, long todoId, Map<String, Object> body) {
        return new TodoWorklogList().handle(ctx(user, TYPE, "POST", todoId, body));
    }

    private static Object deleteWorklog(String user, long todoId, long worklogId) {
        return new TodoWorklogItem().handle(ctx(user, TYPE, "DELETE", todoId, "worklogId", worklogId, null));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> commentList(long todoId) {
        return (List<Map<String, Object>>) ((Map<String, Object>)
                new TodoCommentList().handle(ctx("alice", TYPE, "GET", todoId, null))).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> activityList(long todoId) {
        return (List<Map<String, Object>>) ((Map<String, Object>)
                new TodoActivity().handle(ctx("alice", TYPE, "GET", todoId, null))).get("data");
    }

    private static int intField(String table, long id, String column) {
        return ((Number) db.one("select " + column + " from " + table + " where id = ?", List.of(id))
                .get(column)).intValue();
    }

    private static int activityCount(long todoId, String kind) {
        return ((Number) db.one("select count(*) as c from pm_todo_activity where todo_id = ? and kind = ?",
                Arrays.asList(todoId, kind)).get("c")).intValue();
    }

    private static ScriptContext ctx(String user, String workType, String method, Long todoId,
                                     Map<String, Object> body) {
        return ctx(user, workType, method, todoId, null, null, body);
    }

    private static ScriptContext ctx(String user, String workType, String method, Long todoId,
                                     String itemKey, Long itemId, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ctx.events = (event, payload) -> {
            if ("board.mention".equals(event)) {
                mentions.add(payload);
            }
        };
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
        if (todoId != null) {
            pathVars.put("id", String.valueOf(todoId));
        }
        if (itemId != null && itemKey != null) {
            pathVars.put(itemKey, String.valueOf(itemId));
        }
        request.pathVars = pathVars;
        request.params = new LinkedHashMap<>();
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
