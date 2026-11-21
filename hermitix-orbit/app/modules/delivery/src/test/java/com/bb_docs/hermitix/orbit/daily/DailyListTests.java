package com.bb_docs.hermitix.orbit.daily;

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
 * 工作汇报列表 / 新建（{@link DailyList}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉三件事：新建必给标题与周期（否则 1001）；**类型只做安全字符 + 大写归一**（非法字符回落 `DAILY`，
 * 自定义类型放行，不做白名单）；`GET` 可按 kind / period / author 过滤，**只出本工作空间的活记录**。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DailyListTests {

    private static final long PROJECT = 1L;
    private static final String WORK_TYPE = "report";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("daily.list.insert")) {
            SqlCatalog.loadText("daily", Files.readString(
                    Path.of("app/modules/delivery/sql/daily/daily.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("daily-list-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("daily.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/delivery/db/migration/V201__daily_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from daily_report");
    }

    @Test
    void postRequiresTitleAndPeriod() {
        assertEquals(1001, code(post(Map.of("period", "2026-10-13"))), "缺标题");
        assertEquals(1001, code(post(Map.of("title", "日报", "period", "   "))), "空白周期");
    }

    @Test
    void postNormalizesKind() {
        long invalid = create(Map.of("title", "甲", "period", "2026-10-13", "kind", "review!"));
        assertEquals("DAILY", kindOf(invalid), "非法字符回落 DAILY");

        long lower = create(Map.of("title", "乙", "period", "2026-10-13", "kind", "weekly"));
        assertEquals("WEEKLY", kindOf(lower), "小写归一为大写");

        long custom = create(Map.of("title", "丙", "period", "2026-10-13", "kind", "REVIEW"));
        assertEquals("REVIEW", kindOf(custom), "自定义类型放行（不做白名单）");
    }

    @Test
    void postStoresAuthorAndBody() {
        long id = create(Map.of("title", "周报", "period", "2026-W42", "kind", "WEEKLY",
                "done", "做完", "plan", "下一步", "risk", "风险", "content", "其它"));
        Map<String, Object> row = db.one("select author, done, plan, risk from daily_report where id = ?",
                List.of(id));
        assertEquals("alice", row.get("author"), "作者取当前用户");
        assertEquals("做完", row.get("done"));
        assertEquals("下一步", row.get("plan"));
        assertEquals("风险", row.get("risk"));
    }

    @Test
    void getFiltersByKindPeriodAuthor() {
        create(Map.of("title", "A", "period", "2026-10-13", "kind", "DAILY"));
        create(Map.of("title", "B", "period", "2026-W42", "kind", "WEEKLY"));
        create(Map.of("title", "C", "period", "2026-10-14", "kind", "DAILY"));

        assertEquals(3, rows(get(null)).size(), "不带过滤全给本工作空间");
        assertEquals(2, rows(get(Map.of("kind", "daily"))).size(), "按类型（小写归一）");
        assertEquals(1, rows(get(Map.of("period", "2026-W42"))).size(), "按周期");
        assertEquals(3, rows(get(Map.of("author", "alice"))).size(), "按作者");
        assertEquals(0, rows(get(Map.of("author", "bob"))).size(), "他人无记录");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static String kindOf(long id) {
        return (String) db.one("select kind from daily_report where id = ?", List.of(id)).get("kind");
    }

    private static long create(Map<String, Object> body) {
        return ((Number) data(post(body)).get("id")).longValue();
    }

    private static Object post(Map<String, Object> body) {
        return call("POST", body, null);
    }

    private static Object get(Map<String, String> params) {
        return call("GET", null, params);
    }

    private static Object call(String method, Map<String, Object> body, Map<String, String> params) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = WORK_TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = new LinkedHashMap<>();
        if (body != null) {
            request.body = new LinkedHashMap<>(body);
        }
        if (params != null) {
            request.params.putAll(params);
        }
        ctx.request = request;
        return new DailyList().handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) env(raw).get("data");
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
