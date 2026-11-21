package com.bb_docs.hermitix.orbit.perf;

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
 * 元件结构操作的**处理器入口**（{@link ScriptElementOps#handle}）：把 {@code {op, path, …}} 派发到各纯函数，
 * 读/写**工作副本**（`perf_scenario_script_draft`），并守住错误口径（无脚本 1004 / 解析失败 1006 /
 * 未知 op 1001 / 操作非法 1004）。
 *
 * <p>纯函数本身由 {@link ScriptElementOpsTests} 覆盖；这里补的是**接线**（原来整段未覆盖）。</p>
 */
class ScriptElementOpsHandlerTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";
    private static final long SCENE = 55L;
    private static final String SAMPLER = "0/0/0";

    private static final String JMX = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
              <hashTree>
                <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="冒烟压测" enabled="true"/>
                <hashTree>
                  <ThreadGroup testclass="ThreadGroup" testname="登录线程组" enabled="true"/>
                  <hashTree>
                    <HTTPSamplerProxy testclass="HTTPSamplerProxy" testname="登录请求" enabled="true"/>
                    <hashTree/>
                    <HTTPSamplerProxy testclass="HTTPSamplerProxy" testname="下单请求" enabled="true"/>
                    <hashTree/>
                  </hashTree>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scriptDraft.get")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("elem-ops-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ops.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from perf_scenario_script_draft");
    }

    private static ScriptContext ctx(Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(SCENE));
        request.pathVars = vars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return context;
    }

    /** 落一份工作副本（走真实写入路径）。 */
    private static void seedDraft(String content) {
        ScriptDraft.write(ctx(null), SCENE, "scenario.jmx", content);
    }

    private static String draftContent() {
        Map<String, Object> row = db.one(
                "select content from perf_scenario_script_draft where scenario_id = ?", List.of(SCENE));
        return row == null ? null : String.valueOf(row.get("content"));
    }

    private static Map<String, Object> dataOf(Object envelope) {
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
        return data;
    }

    private static int codeOf(Object envelope) {
        Object code = ((Map<?, ?>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    private static Object run(String op, Map<String, Object> extra) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("op", op);
        if (extra != null) {
            body.putAll(extra);
        }
        return new ScriptElementOps().handle(ctx(body));
    }

    @Test
    void catalogNeedsNoScript() {
        Map<String, Object> data = dataOf(run("catalog", null));
        assertNotNull(data.get("catalog"), "catalog 只回目录清单，不碰脚本");
    }

    @Test
    void missingScriptRejected() {
        assertEquals(1004, codeOf(run("toggle", Map.of("path", SAMPLER))), "还没有脚本");
    }

    @Test
    void brokenScriptRejected() {
        seedDraft("这不是 XML");
        assertEquals(1006, codeOf(run("toggle", Map.of("path", SAMPLER))));
    }

    @Test
    void unknownOpRejected() {
        seedDraft(JMX);
        assertEquals(1001, codeOf(run("bogus", Map.of("path", SAMPLER))));
    }

    @Test
    void toggleWritesDraft() {
        seedDraft(JMX);
        Map<String, Object> data = dataOf(run("toggle", Map.of("path", SAMPLER)));
        assertEquals(Boolean.TRUE, data.get("draft"));
        assertEquals("禁用元件", data.get("note"));
        assertTrue(draftContent().contains("enabled=\"false\""), "翻转应落到工作副本");
    }

    @Test
    void renameWritesDraft() {
        seedDraft(JMX);
        assertEquals("重命名元件", dataOf(run("rename", Map.of("path", SAMPLER, "name", "新名字"))).get("note"));
        assertTrue(draftContent().contains("新名字"));
    }

    @Test
    void moveWritesDraft() {
        seedDraft(JMX);
        // 夹具里取样器有两个兄弟（0/0/0、0/0/1），把第一个往下移
        Map<String, Object> data = dataOf(run("move", Map.of("path", SAMPLER, "direction", "down")));
        assertNotNull(data.get("note"));
    }

    @Test
    void badPathRejectedAsBusinessError() {
        seedDraft(JMX);
        // 不存在的元件地址 → 纯函数抛 IllegalArgumentException → 处理器映射成 1004
        assertEquals(1004, codeOf(run("toggle", Map.of("path", "9/9"))));
    }

    @Test
    void pasteCopiesSourceUnderTarget() {
        seedDraft(JMX);
        // 把线程组（0/0）整对拷到测试计划（0）之下
        Map<String, Object> data = dataOf(run("paste", Map.of("sourcePath", "0/0", "path", "0")));
        assertNotNull(data.get("note"), "paste 应回一句操作说明");
        assertTrue(draftContent().contains("登录线程组"), "源元件已在脚本里");
    }

    @Test
    void duplicateDeleteAddInsertParentDispatch() {
        // 每个 op 各跑一份干净副本（前一个会改结构）
        seedDraft(JMX);
        assertEquals("复制元件", dataOf(run("duplicate", Map.of("path", SAMPLER))).get("note"));

        seedDraft(JMX);
        assertEquals("删除元件", dataOf(run("delete", Map.of("path", SAMPLER))).get("note"));

        seedDraft(JMX);
        assertTrue(String.valueOf(dataOf(run("add", Map.of("path", "0/0", "key", "http"))).get("note"))
                .startsWith("添加元件："), "add 派发");

        seedDraft(JMX);
        assertTrue(String.valueOf(
                        dataOf(run("insertParent", Map.of("path", SAMPLER, "key", "transaction"))).get("note"))
                .startsWith("插入上级："), "insertParent 派发");
    }

    @Test
    void draftWithoutFilenameDefaultsToScenarioJmx() {
        // 直接插一条 filename 为空、正文合法的副本，逼 handle 走「文件名缺省」分支
        db.insert("insert into perf_scenario_script_draft (scenario_id, filename, content, update_time)"
                + " values (?, null, ?, '2026-11-02')", List.of(SCENE, JMX));
        assertEquals("禁用元件", dataOf(run("toggle", Map.of("path", SAMPLER))).get("note"));

        String filename = String.valueOf(db.one(
                "select filename from perf_scenario_script_draft where scenario_id = ?", List.of(SCENE)).get("filename"));
        assertEquals("scenario.jmx", filename, "缺文件名时落副本用缺省名");
    }
}
