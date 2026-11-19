package com.bb_docs.hermitix.orbit.diagnosis;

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
 * 问题分析：分析案 + 线索 + 分析（{@link DiagCaseList} / {@link DiagCaseItem} / {@link DiagClueList} /
 * {@link DiagClueItem} / {@link DiagAnalyze}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉四件事：分析案**按项目 × 工作类型隔离**（越界一律 1004）；状态只认 OPEN / ANALYZING / RESOLVED，
 * 其它一律回落 OPEN；线索类型同样只认白名单（其余回落 TEXT）；**分析**把「现象 + 全部线索文本」汇总后
 * 逐条跑规则库，命中关键词即给出建议——这是本插件的核心。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DiagnosisCaseTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("diagnosis.caseList.insert")) {
            SqlCatalog.loadText("diagnosis", Files.readString(
                    Path.of("app/plugins/diagnosis/sql/diagnosis.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("diagnosis-case-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("diag.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/diagnosis/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from diag_clue");
        db.execute("delete from diag_case");
        db.execute("delete from diag_rule");
    }

    // ── 分析案 ──────────────────────────────────────────────────────────

    @Test
    void caseListRequiresTitleNormalizesStatusAndFilters() {
        assertEquals(1001, code(new DiagCaseList().handle(ctx("POST", null, null, Map.of("title", " ")))));

        long a = createCase("登录变慢", "高峰期响应时间升高", "xx");
        assertEquals("OPEN", db.one("select status from diag_case where id = ?", List.of(a)).get("status"),
                "非法状态回落 OPEN");
        createCase("下单超时", "支付回调 error rate 升高", "RESOLVED");

        assertEquals(2, listCases(null).size(), "本项目 × 工作类型");
        assertEquals(1, listCases(Map.of("status", "RESOLVED")).size(), "按状态");
        assertEquals(1, listCases(Map.of("keyword", "登录")).size(), "标题命中");
        assertEquals(1, listCases(Map.of("keyword", "回调")).size(), "现象命中");
        assertEquals(0, ((Number) listCases(null).get(0).get("clueCount")).intValue(), "初始无线索");

        // 别的工作类型不可见
        db.execute("insert into diag_case (project_id, work_type, title, status, is_deleted,"
                + " create_time, update_time) values (?, 'api', '别类型', 'OPEN', 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                List.of(PROJECT));
        assertEquals(2, listCases(null).size(), "仍只本工作类型");
    }

    @Test
    void caseItemScopedReadUpdateDelete() {
        long a = createCase("甲", "现象", "ANALYZING");
        long b = createCase("乙", "现象", "RESOLVED");

        assertEquals("甲", data(new DiagCaseItem().handle(ctx("GET", a, null, null))).get("title"));
        assertEquals(1004, code(new DiagCaseItem().handle(ctx("GET", 999999L, null, null))), "不存在");
        assertEquals(1004, code(caseGet(PROJECT, "api", a)), "别的工作类型取不到");
        assertEquals(1004, code(caseGet(2L, TYPE, a)), "别的项目取不到");

        assertEquals(1001, code(new DiagCaseItem().handle(ctx("PUT", a, null, Map.of("title", " ")))), "空标题");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "甲改");
        body.put("symptom", "新现象");
        body.put("status", "RESOLVED");
        body.put("tags", "支付,慢");
        assertEquals(a, ((Number) data(new DiagCaseItem().handle(ctx("PUT", a, null, body))).get("id")).longValue());
        Map<String, Object> row = db.one("select title, symptom, status, tags from diag_case where id = ?", List.of(a));
        assertEquals("甲改", row.get("title"));
        assertEquals("RESOLVED", row.get("status"));
        assertEquals("支付,慢", row.get("tags"));

        assertEquals(1, data(new DiagCaseItem().handle(ctx("DELETE", a, null, null))).get("deleted"));
        assertEquals(1, intField("is_deleted", a), "软删");
        assertEquals(1004, code(new DiagCaseItem().handle(ctx("GET", a, null, null))), "删后取不到");
        assertEquals(1, listCases(null).size(), "列表里也没了（只剩乙）");
    }

    // ── 线索 ────────────────────────────────────────────────────────────

    @Test
    void clueCrudKindWhitelistAndCount() {
        long a = createCase("甲", "现象", "OPEN");

        assertEquals(1004, code(cluePost(999999L, Map.of("content", "x"))), "案不存在");
        assertEquals(1001, code(cluePost(a, Map.of("content", "  "))), "空内容");

        long c1 = clueOk(a, Map.of("content", "AWR 片段", "kind", "awr", "title", "awr 报告"));
        long c2 = clueOk(a, Map.of("content", "日志", "kind", "XXX"));
        long c3 = clueOk(a, Map.of("content", "纯文本"));
        assertEquals("AWR", clueField(c1, "kind"), "小写归一为大写白名单值");
        assertEquals("TEXT", clueField(c2, "kind"), "非法类型回落 TEXT");
        assertEquals("TEXT", clueField(c3, "kind"), "缺省 TEXT");

        List<Map<String, Object>> clues = clueList(a);
        assertEquals(3, clues.size());
        assertEquals(c1, ((Number) clues.get(0).get("id")).longValue(), "按 id 升序");
        assertEquals(3, ((Number) listCases(null).get(0).get("clueCount")).intValue(), "案上带线索条数");

        long other = createCase("乙", "现象", "OPEN");
        assertEquals(0, data(new DiagClueItem().handle(clueCtx(other, c1))).get("deleted"),
                "线索不属于该案：删 0 行");
        assertEquals(1004, code(new DiagClueItem().handle(clueCtx(other, c1, 999999L))), "案不存在");
        assertEquals(1, data(new DiagClueItem().handle(clueCtx(a, c1))).get("deleted"));
        assertEquals(2, clueList(a).size());
    }

    // ── 分析（核心）────────────────────────────────────────────────────

    @Test
    void analyzeAggregatesTextAndMatchesRules() {
        long a = createCase("响应变慢", "数据库 Full GC 频繁", "OPEN");
        clueOk(a, Map.of("content", "jstack 显示线程阻塞", "kind", "LOG"));

        Map<String, Object> out = data(new DiagAnalyze().handle(ctx("GET", a, null, null)));
        assertEquals(a, ((Number) out.get("caseId")).longValue());
        assertEquals(1, ((Number) out.get("clueCount")).intValue());
        assertTrue(((Number) out.get("ruleCount")).intValue() > 0, "首次分析会种入内置规则");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> matched = (List<Map<String, Object>>) out.get("matched");
        assertTrue(names(matched).contains("Full GC / 频繁 GC"), "现象命中 JVM 规则");
        assertTrue(names(matched).contains("线程阻塞 / 死锁"), "线索命中线程阻塞规则");
        for (Map<String, Object> m : matched) {
            assertTrue(!((List<?>) m.get("matchedKeywords")).isEmpty(), "命中项都有关键词");
        }

        assertEquals(1004, code(new DiagAnalyze().handle(ctx("GET", 999999L, null, null))), "案不存在");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static List<String> names(List<Map<String, Object>> matched) {
        return matched.stream().map(m -> String.valueOf(m.get("name"))).toList();
    }

    private static long createCase(String title, String symptom, String status) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("symptom", symptom);
        body.put("status", status);
        return ((Number) data(new DiagCaseList().handle(ctx("POST", null, null, body))).get("id")).longValue();
    }

    private static long clueOk(long caseId, Map<String, Object> body) {
        return ((Number) data(new DiagClueList().handle(ctx("POST", caseId, null, body))).get("id")).longValue();
    }

    private static Object cluePost(long caseId, Map<String, Object> body) {
        return new DiagClueList().handle(ctx("POST", caseId, null, body));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listCases(Map<String, Object> params) {
        return (List<Map<String, Object>>) ((Map<String, Object>)
                new DiagCaseList().handle(ctx("GET", null, params, null))).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> clueList(long caseId) {
        return (List<Map<String, Object>>) ((Map<String, Object>)
                new DiagClueList().handle(ctx("GET", caseId, null, null))).get("data");
    }

    private static Object clueField(long clueId, String column) {
        return db.one("select " + column + " from diag_clue where id = ?", List.of(clueId)).get(column);
    }

    private static int intField(String column, long id) {
        return ((Number) db.one("select " + column + " from diag_case where id = ?", List.of(id))
                .get(column)).intValue();
    }

    private static Object caseGet(long projectId, String workType, long id) {
        return new DiagCaseItem().handle(ctx(projectId, workType, "GET", id, null, null, null));
    }

    private static ScriptContext clueCtx(long caseId, long clueId) {
        return clueCtx(caseId, clueId, null);
    }

    private static ScriptContext clueCtx(long caseId, long clueId, Long overrideCase) {
        long effective = overrideCase != null ? overrideCase : caseId;
        return ctx(PROJECT, TYPE, "DELETE", effective, clueId, null, null);
    }

    private static ScriptContext ctx(String method, Long id, Map<String, Object> params, Map<String, Object> body) {
        return ctx(PROJECT, TYPE, method, id, null, params, body);
    }

    private static ScriptContext ctx(long projectId, String workType, String method, Long id, Long clueId,
                                     Map<String, Object> params, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", projectId);
        ctx.project = project;
        ctx.workType = workType;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", 7L);
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        Map<String, String> pathVars = new LinkedHashMap<>();
        if (id != null) {
            pathVars.put("id", String.valueOf(id));
        }
        if (clueId != null) {
            pathVars.put("clueId", String.valueOf(clueId));
        }
        request.pathVars = pathVars;
        request.params = new LinkedHashMap<>();
        if (params != null) {
            for (Map.Entry<String, Object> e : params.entrySet()) {
                request.params.put(e.getKey(), String.valueOf(e.getValue()));
            }
        }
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
