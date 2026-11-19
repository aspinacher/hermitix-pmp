package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MessagePreferenceStore;
import com.bb_docs.hermitix.orbit.data.MessageStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.notify.NotifyKit;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 站内消息中心（{@link MessageRoutes} + {@link NotifyKit}）的处理器层用例：真 SQLite + 真内核 SQL 目录 +
 * 真 {@link Router}（经 {@code register} 匹配后直调），不涉网。
 *
 * <p>钉住：写入方唯一（NotifyKit 落库、按偏好 inapp 过滤）、本人维度隔离（看不到 / 标不了别人的）、
 * 单条 / 全部已读、偏好整表替换与清空、页头未读聚合。</p>
 */
class MessageRoutesTests {

    private static Database database;
    private static DataAccess db;
    private static Router router;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("message-routes-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("msg.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));

        router = new Router();
        new MessageRoutes(new MessageStore(database), new MessagePreferenceStore(database)).register(router);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from me_message");
        db.execute("delete from me_message_pref");
    }

    private static ScriptContext ctx(long userId) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        context.request = request;
        if (userId > 0) {
            context.user = Map.of("userId", userId);
        }
        return context;
    }

    /** 经真 Router 匹配后直调处理器。路径给**具体**的（含真实 id），pathVars 由匹配填。 */
    private static Object call(String method, String path, ScriptContext ctx, Map<String, String> params) {
        Map<String, Object> matched = router.match(method, path);
        assertTrue(matched != null, "路由未命中：" + method + " " + path);
        ctx.request.method = method;
        ctx.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        if (params != null) {
            ctx.request.params.putAll(params);
        }
        return ((ApiHandler) matched.get("handler")).handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Object data(Object envelope) {
        assertEquals(0, ((Number) ((Map<String, Object>) envelope).get("code")).intValue());
        return ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataMap(Object envelope) {
        return (Map<String, Object>) data(envelope);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> dataList(Object envelope) {
        return (List<Map<String, Object>>) data(envelope);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOf(Object page) {
        return (List<Map<String, Object>>) ((Map<String, Object>) page).get("list");
    }

    private static void seedMessage(long recipient, String category, String title) {
        NotifyKit.send(ctx(recipient), recipient, category, title, null);
    }

    /** 取某收件人最早一条消息的 id（测试里只有零星几条，取最小即可）。 */
    private static long firstMessageId(long recipient) {
        return ((Number) db.list("select id from me_message where recipient_id = ? order by id", List.of(recipient))
                .get(0).get("id")).longValue();
    }

    // ---------- 写入方唯一 + 偏好过滤 ----------

    @Test
    void notifyKitWritesAndListReturnsIt() {
        seedMessage(1, "defect.assigned", "缺陷指派给你");
        Map<String, Object> page = dataMap(call("GET", "/api/v1/me/messages", ctx(1), null));
        List<Map<String, Object>> list = listOf(page);
        assertEquals(1, list.size());
        assertEquals("缺陷指派给你", list.get(0).get("title"));
        assertEquals(1L, ((Number) page.get("unread")).longValue());
    }

    @Test
    void notifyKitSkipsWhenInappDisabled() {
        db.execute("insert into me_message_pref (user_id, category, inapp, email) values (?, ?, 0, 0)",
                Arrays.asList(1L, "defect.assigned"));
        seedMessage(1, "defect.assigned", "不该落库");
        seedMessage(1, "defect.created", "应落库");
        assertEquals(1, db.count("select count(*) from me_message where recipient_id = 1", List.of()));
    }

    @Test
    void notifyKitIgnoresInvalidRecipient() {
        NotifyKit.send(ctx(0), 0, "x", "无收件人", null);
        assertEquals(0, db.count("select count(*) from me_message", List.of()));
    }

    // ---------- 列表：filter=unread / 本人隔离 ----------

    @Test
    void filterUnreadExcludesRead() {
        seedMessage(1, "a", "一");
        seedMessage(1, "b", "二");
        call("POST", "/api/v1/me/messages/" + firstMessageId(1) + "/read", ctx(1), null);
        List<Map<String, Object>> list = listOf(dataMap(
                call("GET", "/api/v1/me/messages", ctx(1), Map.of("filter", "unread"))));
        assertEquals(1, list.size());
        assertEquals("二", list.get(0).get("title"));
    }

    @Test
    void listOnlyShowsOwnMessages() {
        seedMessage(1, "a", "我的");
        seedMessage(2, "a", "别人的");
        List<Map<String, Object>> list = listOf(dataMap(call("GET", "/api/v1/me/messages", ctx(1), null)));
        assertEquals(1, list.size());
        assertEquals("我的", list.get(0).get("title"));
    }

    // ---------- 已读 ----------

    @Test
    void markReadOnlyOwnMessage() {
        seedMessage(1, "a", "我的");
        long id = firstMessageId(1);
        // 别人去标我的 → 404
        assertThrows(ApiException.class,
                () -> call("POST", "/api/v1/me/messages/" + id + "/read", ctx(2), null));
        // 自己标自己的 → 成功，未读归零
        Map<String, Object> result = dataMap(call("POST", "/api/v1/me/messages/" + id + "/read", ctx(1), null));
        assertEquals(0L, ((Number) result.get("unread")).longValue());
    }

    @Test
    void markAllReadClearsUnread() {
        seedMessage(1, "a", "一");
        seedMessage(1, "b", "二");
        seedMessage(2, "a", "别人的");
        call("POST", "/api/v1/me/messages/read-all", ctx(1), null);
        assertEquals(0, db.count(
                "select count(*) from me_message where recipient_id = 1 and read_at is null", List.of()));
        assertEquals(1, db.count(
                "select count(*) from me_message where recipient_id = 2 and read_at is null", List.of()));
    }

    // ---------- 偏好 ----------

    @Test
    void preferencesReplaceAndClear() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("preferences", List.of(
                Map.of("category", "defect.assigned", "inapp", false, "email", true),
                Map.of("category", "defect.created", "inapp", true, "email", false)));
        ScriptContext first = ctx(1);
        first.request.body = body;
        assertEquals(2, dataList(call("PUT", "/api/v1/me/message-preferences", first, null)).size());

        // 再存一份更小的 → 旧的被清（整表替换）
        Map<String, Object> body2 = new LinkedHashMap<>();
        body2.put("preferences", List.of(Map.of("category", "defect.created", "inapp", true, "email", false)));
        ScriptContext second = ctx(1);
        second.request.body = body2;
        assertEquals(1, dataList(call("PUT", "/api/v1/me/message-preferences", second, null)).size());

        // 空体 → 清空
        ScriptContext third = ctx(1);
        assertEquals(0, dataList(call("PUT", "/api/v1/me/message-preferences", third, null)).size());
        assertEquals(0, db.count("select count(*) from me_message_pref", List.of()));
    }

    @Test
    void preferencesRejectNonArray() {
        ScriptContext ctx = ctx(1);
        ctx.request.body = Map.of("preferences", "nope");
        assertThrows(ApiException.class, () -> call("PUT", "/api/v1/me/message-preferences", ctx, null));
    }

    // ---------- 页头聚合 ----------

    @Test
    void summaryCountsUnread() {
        seedMessage(1, "a", "一");
        seedMessage(1, "b", "二");
        Map<String, Object> summary = dataMap(call("GET", "/api/v1/me/summary", ctx(1), null));
        assertEquals(2L, ((Number) summary.get("unreadMessages")).longValue());
    }
}
