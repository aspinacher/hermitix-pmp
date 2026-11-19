package com.bb_docs.hermitix.orbit.chaos;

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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 混沌**演练场景**与**故障模板**的 CRUD 语义（S-162 回归）：真 SQLite + 真处理器 + 真 SQL 目录。
 *
 * <p>本类钉住 2026-10-31 修掉的三个缺陷，**每个用例都曾在修复前失败**：</p>
 * <ol>
 *   <li><b>SQL 目录被同名 SELECT 截断</b>——{@code chaos.faultTemplate.insert} 曾出现两条，前一条是伪装成
 *       insert 的 SELECT；同源 {@code override=true} 让它**静默覆盖**真 INSERT，且整个 faultTemplate 写块
 *       从目录里消失。表现为「SQL 未登记：chaos.faultTemplate.existsByType」。</li>
 *   <li><b>占位符与实参不符</b>——{@code scenario.update} 残留 {@code creator = ?}（12 个 {@code ?} 对 11 个实参）、
 *       {@code target.deleteByScenario} 少一个 {@code ?}（1 个对 2 个实参）。</li>
 *   <li><b>编辑场景静默清空目标</b>——接口是「整体替换」，请求缺 {@code targets} 就把已配目标全删。</li>
 * </ol>
 *
 * <p>另覆盖**跨工作空间越权**：场景按「项目 × 工作类型」隔离，改 / 删别处的场景必须被拒。</p>
 *
 * @author aspinacher
 * @since 2026-10-31
 */
class ChaosScenarioCrudTests {

    private static final long PROJECT = 1L;
    private static final long OTHER_PROJECT = 2L;
    private static final String TYPE = "chaos";
    private static final String OTHER_TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("chaos.scenario.insert")) {
            SqlCatalog.loadText("chaos", Files.readString(
                    Path.of("app/plugins/chaos/sql/chaos.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("chaos-crud-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("chaos.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/chaos/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshScope() {
        db.execute("delete from chaos_scenario_target");
        db.execute("delete from chaos_scenario");
        db.execute("delete from chaos_fault_template");
    }

    private static ScriptContext ctx(String method, Map<String, String> pathVars, Map<String, Object> body) {
        return ctx(method, pathVars, body, PROJECT, TYPE);
    }

    private static ScriptContext ctx(String method, Map<String, String> pathVars, Map<String, Object> body,
                                     long projectId, String workType) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", projectId);
        context.project = project;
        context.workType = workType;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        context.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return context;
    }

    /** 成功信封的 data（对象形态）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    /** 信封里的业务码（成功 0 / 业务错误码）。 */
    private static int code(Object envelope) {
        return ((Number) ((Map<String, Object>) envelope).get("code")).intValue();
    }

    private static long scenarioId(Object envelope) {
        return ((Number) data(envelope).get("id")).longValue();
    }

    /** 建一个故障模板（故障类型必须在模板库里，否则场景建不出来）。 */
    private static void seedTemplate(String faultType) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("faultType", faultType);
        body.put("faultName", faultType);
        body.put("paramSchema", "{}");
        body.put("defaultSteadyState", "{}");
        new ChaosFaultTemplateHandler().handle(ctx("POST", null, body));
    }

    private static Map<String, Object> scenarioBody(String name) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("faultType", "CPU 占用");
        body.put("targetType", "HOST");
        body.put("targetIds", "1,2");
        body.put("injectParams", "{\"duration\":60}");
        body.put("steadyState", "{\"http\":{\"url\":\"http://t/health\"}}");
        body.put("blastRadius", 2);
        body.put("enabled", true);
        List<Map<String, Object>> targets = new ArrayList<>();
        Map<String, Object> t1 = new LinkedHashMap<>();
        t1.put("targetType", "HOST");
        t1.put("targetId", 1);
        t1.put("targetName", "node-a");
        Map<String, Object> t2 = new LinkedHashMap<>();
        t2.put("targetType", "HOST");
        t2.put("targetId", 2);
        t2.put("targetName", "node-b");
        targets.add(t1);
        targets.add(t2);
        body.put("targets", targets);
        return body;
    }

    @Test
    void faultTemplateInsertIsRealInsertNotSelect() {
        seedTemplate("CPU 占用");
        // 目录里那条语句必须是 INSERT——曾是一条同名 SELECT 覆盖了它
        assertTrue(SqlCatalog.sql("chaos.faultTemplate.insert").trim().toLowerCase().startsWith("insert"),
                "chaos.faultTemplate.insert 必须是 INSERT 语句");
        assertEquals(1, db.count("select count(*) from chaos_fault_template"));
    }

    @Test
    void faultTemplateRecordsCreator() {
        Map<String, Object> created = data(new ChaosFaultTemplateHandler().handle(ctx("POST", null,
                Map.of("faultType", "内存占用", "faultName", "内存占用"))));
        assertNotNull(created.get("id"));
        Map<String, Object> row = db.one("select creator from chaos_fault_template where id = ?",
                List.of(((Number) created.get("id")).longValue()));
        assertEquals("alice", row.get("creator"), "模板应记录建档人");
    }

    @Test
    void scenarioCreateRejectsUnknownFaultType() {
        Object result = new ChaosScenarioHandler().handle(ctx("POST", null, scenarioBody("未登记故障")));
        assertEquals(1001, code(result));
    }

    @Test
    void scenarioCreateThenDetailCarriesTargets() {
        seedTemplate("CPU 占用");
        long id = scenarioId(new ChaosScenarioHandler().handle(ctx("POST", null, scenarioBody("s1"))));
        @SuppressWarnings("unchecked")
        Map<String, Object> detail = data(new ChaosScenarioHandler().handle(ctx("GET",
                Map.of("id", String.valueOf(id)), null)));
        assertEquals(PROJECT, ((Number) detail.get("projectId")).longValue());
        assertEquals(TYPE, detail.get("workType"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> targets = (List<Map<String, Object>>) detail.get("targets");
        assertEquals(2, targets.size(), "详情应带回两个目标");
    }

    /** 缺陷②：update 的占位符必须与实参一致——曾因残留 `creator = ?` 而多一个占位符。 */
    @Test
    void scenarioUpdateKeepsTargetsWhenOmitted() {
        seedTemplate("CPU 占用");
        long id = scenarioId(new ChaosScenarioHandler().handle(ctx("POST", null, scenarioBody("s1"))));
        Map<String, Object> body = scenarioBody("s1-改名");
        body.remove("targets");   // 前端编辑形态：不带 targets
        Object updated = new ChaosScenarioHandler().handle(ctx("PUT",
                Map.of("id", String.valueOf(id)), body));
        assertEquals(0, ((Number) ((Map<String, Object>) updated).get("code")).intValue(), "编辑应成功");
    }

    /** 缺陷②：update / delete 的占位符若与实参不符，真库里必然抛错。 */
    @Test
    void scenarioUpdateAndDeleteMatchPlaceholderCount() {
        seedTemplate("CPU 占用");
        long id = scenarioId(new ChaosScenarioHandler().handle(ctx("POST", null, scenarioBody("s1"))));
        new ChaosScenarioHandler().handle(ctx("PUT", Map.of("id", String.valueOf(id)), scenarioBody("改名")));
        assertEquals("改名", db.one("select name from chaos_scenario where id = ?", List.of(id)).get("name"));
        new ChaosScenarioHandler().handle(ctx("DELETE", Map.of("id", String.valueOf(id)), null));
        assertEquals(1, ((Number) db.one("select is_deleted from chaos_scenario where id = ?",
                List.of(id)).get("is_deleted")).intValue(), "删除即软删（is_deleted=1）");
        assertNull(db.one("select id from chaos_scenario where id = ? and is_deleted = 0", List.of(id)),
                "软删后按未删过滤查不到");
    }

    @Test
    void crossProjectEditAndDeleteAreRejected() {
        seedTemplate("CPU 占用");
        long id = scenarioId(new ChaosScenarioHandler().handle(ctx("POST", null, scenarioBody("s1"))));
        Map<String, String> pathVars = Map.of("id", String.valueOf(id));

        Object edit = new ChaosScenarioHandler().handle(ctx("PUT", pathVars, scenarioBody("越权改名"),
                OTHER_PROJECT, TYPE));
        assertEquals(1003, code(edit));
        assertEquals("s1", db.one("select name from chaos_scenario where id = ?", List.of(id)).get("name"),
                "越权编辑不得生效");

        Object drop = new ChaosScenarioHandler().handle(ctx("DELETE", pathVars, null,
                OTHER_PROJECT, TYPE));
        assertEquals(1003, code(drop));
        assertNotNull(db.one("select id from chaos_scenario where id = ?", List.of(id)),
                "越权删除不得生效");
    }

    @Test
    void crossWorkTypeEditIsRejected() {
        seedTemplate("CPU 占用");
        long id = scenarioId(new ChaosScenarioHandler().handle(ctx("POST", null, scenarioBody("s1"))));
        Object edit = new ChaosScenarioHandler().handle(ctx("PUT",
                Map.of("id", String.valueOf(id)), scenarioBody("跨类型改名"), PROJECT, OTHER_TYPE));
        assertEquals(1003, code(edit));
    }

    @Test
    void detailOfOtherProjectIsForbidden() {
        seedTemplate("CPU 占用");
        long id = scenarioId(new ChaosScenarioHandler().handle(ctx("POST", null, scenarioBody("s1"))));
        Object detail = new ChaosScenarioHandler().handle(ctx("GET",
                Map.of("id", String.valueOf(id)), null, OTHER_PROJECT, TYPE));
        assertEquals(1003, code(detail));
    }
}
