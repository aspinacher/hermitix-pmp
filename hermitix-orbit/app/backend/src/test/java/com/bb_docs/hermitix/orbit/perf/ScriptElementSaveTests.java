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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 脚本编辑器改**单个元件**属性（{@link ScriptElementSave}）的处理器层用例：
 * 真 SQLite + 真 SQL 目录 + 真 {@link LocalFileStore}。
 *
 * <p>按**地址**（`0/1/2`）找元件、改属性，落**工作副本**（不产生版本）。钉住错误分支：
 * 缺地址 1001、还没有脚本 1004、脚本解析失败 1006、**地址对不上回 1004**（让界面刷新重试，不"猜"）；
 * 以及成功路径——改完存回副本。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ScriptElementSaveTests {

    private static final long PROJECT = 6L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 51L;

    private static final String JMX = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
              <hashTree>
                <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="冒烟压测" enabled="true"/>
                <hashTree>
                  <ThreadGroup testclass="ThreadGroup" testname="登录线程组" enabled="true">
                    <stringProp name="ThreadGroup.num_threads">20</stringProp>
                  </ThreadGroup>
                  <hashTree/>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scriptDraft.get")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("script-element-save-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("elem.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
    void clean() {
        db.execute("delete from perf_scenario_script_draft");
        db.execute("delete from perf_scenario_file");
    }

    @Test
    void missingPathRejected() {
        assertEquals(1001, code(run(Map.of())), "缺元件地址 → 1001（先于「有没有脚本」校验）");
    }

    @Test
    void noScriptRejected() {
        assertEquals(1004, code(run(Map.of("path", "0"))), "还没有脚本 → 1004");
    }

    @Test
    void unparsableDraftRejected() {
        seedDraft("bad content, not xml");
        assertEquals(1006, code(run(Map.of("path", "0"))), "脚本解析失败 → 1006");
    }

    @Test
    void unknownAddressRejected() {
        seedDraft(JMX);
        assertEquals(1004, code(run(Map.of("path", "9/9"))), "地址对不上 → 1004（不猜）");
    }

    @Test
    void appliesAttrsIntoDraft() throws Exception {
        seedDraft(JMX);
        String path = (String) JmxElements.tree(JMX).get(0).get("id");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("path", path);
        body.put("attrs", Map.of("testname", "冒烟压测-改"));
        body.put("props", List.of(Map.of("tag", "stringProp", "name", "x", "value", "y")));

        Map<String, Object> data = data(run(body));
        assertEquals(Boolean.TRUE, data.get("draft"), "改动落工作副本");
        assertEquals(path, data.get("path"));

        String stored = String.valueOf(db.one("select content from perf_scenario_script_draft where scenario_id = ?",
                List.of(SCENARIO)).get("content"));
        assertTrue(stored.contains("冒烟压测-改"), "副本正文已含新名字：" + stored);
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void seedDraft(String content) {
        db.execute("insert into perf_scenario_script_draft (scenario_id, filename, content, update_time)"
                + " values (?, 's.jmx', ?, '2026-01-01 00:00:00')", List.of(SCENARIO, content));
    }

    private static Object run(Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db, files);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(SCENARIO));
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return new ScriptElementSave().handle(ctx);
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
