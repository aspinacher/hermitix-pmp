package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JMX 脚本确认表（{@link ScriptChecklist}）的处理器层用例：真 SQLite + 真 {@link LocalFileStore}，
 * 直接调用 handler。覆盖「无脚本（hasScript=false）/ 上传脚本自动判定九项与证据 / 解析失败 1006 /
 * 人工复核覆盖自动判定 / 证据超 5 条截断 / POST 复核的插入与更新、非法行跳过 / 缺 items 报 1001」。
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ScriptChecklistTests {

    private static final long PROJECT = 5L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 66L;

    /** 一份覆盖全部九项判定点的 JMX（每个元件后跟一个 hashTree，符合 JMeter 的真实结构）。 */
    private static final String FULL_JMX = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2">
              <hashTree>
                <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="测试计划" enabled="true"/>
                <hashTree>
                  <ThreadGroup guiclass="ThreadGroupGui" testclass="ThreadGroup" testname="线程组-A" enabled="true"/>
                  <hashTree>
                    <HTTPSamplerProxy guiclass="HttpTestSampleGui" testclass="HTTPSamplerProxy" testname="登录" enabled="true">
                      <boolProp name="HTTPSampler.use_keepalive">true</boolProp>
                    </HTTPSamplerProxy>
                    <hashTree>
                      <CSVDataSet guiclass="TestBeanGUI" testclass="CSVDataSet" testname="用户数据" enabled="true"/>
                      <hashTree/>
                      <RegexExtractor guiclass="RegexExtractorGui" testclass="RegexExtractor" testname="提取 token" enabled="true"/>
                      <hashTree/>
                      <ResponseAssertion guiclass="AssertionGui" testclass="ResponseAssertion" testname="断言 200" enabled="true"/>
                      <hashTree/>
                      <SynchronizingTimer guiclass="SynchronizingTimerGui" testclass="SynchronizingTimer" testname="集合点-100" enabled="true"/>
                      <hashTree/>
                      <ConstantTimer guiclass="ConstantTimerGui" testclass="ConstantTimer" testname="思考 1000ms" enabled="true"/>
                      <hashTree/>
                      <ResultCollector guiclass="ViewResultsFullVisualizer" testclass="ResultCollector" testname="查看结果树" enabled="true"/>
                      <hashTree/>
                    </hashTree>
                    <TransactionController guiclass="TransactionControllerGui" testclass="TransactionController" testname="事务-登录流程" enabled="true"/>
                    <hashTree/>
                  </hashTree>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scriptCheck.list")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("script-checklist-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("checklist.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        files = new LocalFileStore(root.resolve("uploads").toString());
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void cleanTables() {
        for (String table : List.of("perf_scenario_file", "perf_script_version",
                "perf_scenario_script_draft", "perf_script_check")) {
            db.execute("delete from " + table);
        }
    }

    // ── GET：无脚本 ────────────────────────────────────────────────────

    @Test
    void noScriptReportsHasScriptFalseAndNothingDetected() {
        Map<String, Object> data = data(new ScriptChecklist().handle(get()));
        assertEquals(Boolean.FALSE, data.get("hasScript"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("items");
        assertEquals(9, items.size(), "九项固定");
        for (Map<String, Object> item : items) {
            assertEquals(Boolean.FALSE, item.get("autoSatisfied"), "无脚本一项都不该自动满足：" + item.get("key"));
            assertTrue(((List<?>) item.get("evidence")).isEmpty(), "无证据");
            assertEquals(Boolean.FALSE, item.get("reviewed"));
        }
    }

    // ── GET：上传脚本 → 自动判定九项 ──────────────────────────────────

    @Test
    void uploadedScriptAutoDetectsAllNineItems() {
        seedJmx(FULL_JMX);
        Map<String, Object> data = data(new ScriptChecklist().handle(get()));
        assertEquals(Boolean.TRUE, data.get("hasScript"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("items");

        assertEvidence(items, "threadGroups", "线程组-A");
        assertEvidence(items, "parameterized", "用户数据");
        assertEvidence(items, "correlation", "提取 token");
        assertEvidence(items, "assertion", "断言 200");
        assertEvidence(items, "sync", "集合点-100");
        assertEvidence(items, "thinkTime", "思考 1000ms");
        assertEvidence(items, "transaction", "事务-登录流程");
        assertEvidence(items, "listener", "查看结果树");
        assertEquals(List.of("HTTP 取样器 keepAlive=true"),
                item(items, "keepAlive").get("evidence"), "keepAlive 由正文特征判定");
        for (Map<String, Object> item : items) {
            assertEquals(Boolean.TRUE, item.get("autoSatisfied"), item.get("key") + " 应检出");
            assertEquals(Boolean.TRUE, item.get("satisfied"), "无人工复核时用自动值");
        }
    }

    @Test
    void malformedScriptReturns1006() {
        seedJmx("<not-xml");
        Object envelope = new ScriptChecklist().handle(get());
        assertEquals(1006, code(envelope), "解析失败应回 1006 而非崩请求");
        assertTrue(String.valueOf(((Map<?, ?>) envelope).get("message")).contains("解析脚本失败"));
    }

    // ── GET：人工复核覆盖自动判定 ─────────────────────────────────────

    @Test
    void reviewOverridesAutoJudgement() {
        seedJmx(FULL_JMX);
        db.execute("insert into perf_script_check (scenario_id, item_key, satisfied, note, reviewer, update_time)"
                + " values (?, 'assertion', 0, '人工判否', 'bob', '2026-11-05')", List.of(SCENARIO));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) data(
                new ScriptChecklist().handle(get())).get("items");
        Map<String, Object> assertion = item(items, "assertion");
        assertEquals(Boolean.TRUE, assertion.get("reviewed"), "有复核行 → reviewed");
        assertEquals(Boolean.FALSE, assertion.get("satisfied"), "复核值压过自动值");
        assertEquals("人工判否", assertion.get("note"));

        Map<String, Object> correlation = item(items, "correlation");
        assertEquals(Boolean.FALSE, correlation.get("reviewed"));
        assertNull(correlation.get("note"), "没复核的行 note 为空");
    }

    @Test
    void evidenceLongerThanFiveIsTruncated() {
        // 结构要合 JMeter 的「元件 + 紧随 hashTree」配对：一个承载线程组，其 hashTree 里放 6 个 CSV 数据文件
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\"?><jmeterTestPlan><hashTree>"
                + "<ThreadGroup testclass=\"ThreadGroup\" testname=\"组\"/><hashTree>");
        for (int i = 0; i < 6; i++) {
            xml.append("<CSVDataSet testclass=\"CSVDataSet\" testname=\"数据").append(i).append("\"/>")
                    .append("<hashTree/>");
        }
        xml.append("</hashTree></hashTree></jmeterTestPlan>");
        seedJmx(xml.toString());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) data(
                new ScriptChecklist().handle(get())).get("items");
        List<?> evidence = (List<?>) item(items, "parameterized").get("evidence");
        assertEquals(5, evidence.size(), "证据最多列 5 条：" + evidence);
        assertEquals("数据0", evidence.get(0));
    }

    // ── POST：存人工复核 ───────────────────────────────────────────────

    @Test
    void saveRequiresItemsArray() {
        assertEquals(1001, code(post(Map.of())));
        assertEquals(1001, code(post(Map.of("items", "不是数组"))));
    }

    @Test
    void saveInsertsThenUpdatesAndSkipsInvalidRows() {
        List<Object> rows = new ArrayList<>();
        rows.add(review("threadGroups", true, "ok"));
        rows.add(review("   ", true, null));   // 空白 key → 跳过
        rows.add("not-a-map");                 // 非对象 → 跳过
        Map<String, Object> noKey = new LinkedHashMap<>();
        noKey.put("satisfied", true);          // 缺 key → 跳过
        rows.add(noKey);

        // 首次：合法行插入（update 命中 0 → insert）
        assertEquals(1, ((Number) data(post(Map.of("items", rows))).get("updated")).intValue(),
                "只有一条合法行");
        Map<String, Object> row = db.one(
                "select satisfied, note, reviewer from perf_script_check where item_key = 'threadGroups'", List.of());
        assertEquals(1, ((Number) row.get("satisfied")).intValue());
        assertEquals("ok", row.get("note"));
        assertEquals("alice", row.get("reviewer"));

        // 再次：同一 key → 走 update，不新增
        assertEquals(1, ((Number) data(post(Map.of("items",
                List.of(review("threadGroups", false, "改判"))))).get("updated")).intValue());
        assertEquals(1, count("select count(*) as c from perf_script_check"), "同 key 覆盖、不新增");
        assertEquals(0, ((Number) db.one("select satisfied from perf_script_check where item_key = 'threadGroups'",
                List.of()).get("satisfied")).intValue());
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void seedJmx(String xml) {
        String stored = files.save("perf/" + PROJECT + "/scenario-" + SCENARIO, "s.jmx",
                xml.getBytes(StandardCharsets.UTF_8));
        db.insert("insert into perf_scenario_file (project_id, work_type, scenario_id, kind, filename,"
                        + " stored_path, size, creator, create_time) values (?, ?, ?, 'JMX', 's.jmx', ?, ?, 'x', '2026-11-05')",
                List.of(PROJECT, TYPE, SCENARIO, stored, xml.length()));
    }

    private static Map<String, Object> review(String key, boolean satisfied, String note) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("key", key);
        row.put("satisfied", satisfied);
        row.put("note", note);
        return row;
    }

    private static ScriptContext get() {
        return ctx("GET");
    }

    private static Object post(Map<String, Object> body) {
        ScriptContext context = ctx("POST");
        context.request.body.putAll(body);
        return new ScriptChecklist().handle(context);
    }

    private static ScriptContext ctx(String method) {
        ScriptContext context = new ScriptContext(db, files);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        context.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = new LinkedHashMap<>(Map.of("id", String.valueOf(SCENARIO)));
        context.request = request;
        return context;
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

    private static int count(String sql) {
        return ((Number) db.one(sql, List.of()).get("c")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> item(List<Map<String, Object>> items, String key) {
        for (Map<String, Object> item : items) {
            if (key.equals(item.get("key"))) {
                return item;
            }
        }
        throw new AssertionError("没有 key=" + key + " 的确认项");
    }

    private static void assertEvidence(List<Map<String, Object>> items, String key, String expected) {
        Map<String, Object> item = item(items, key);
        @SuppressWarnings("unchecked")
        List<String> evidence = (List<String>) item.get("evidence");
        assertEquals(List.of(expected), evidence, key + " 的证据");
        assertFalse(evidence.isEmpty());
    }
}
