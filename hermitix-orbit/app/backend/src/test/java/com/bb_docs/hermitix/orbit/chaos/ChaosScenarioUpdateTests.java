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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ChaosScenarioHandler} 的**整体替换（update）守卫链与目标替换边界**（TD-1）：
 * update 的七道校验此前整块未覆盖（名称 / 同名 1005 / 故障类型存在 / 目标类型 /
 * 目标 / 稳态 / 爆炸半径），以及 `replaceTargets` 的两条 continue（空目标类型跳过、
 * 字符串数字 id 解析）。
 *
 * <p>真 SQLite + 真 chaos SQL 目录；故障模板先种一行（存在性校验的数据源）。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class ChaosScenarioUpdateTests {

    private static Database database;
    private static DataAccess db;
    private final ChaosScenarioHandler handler = new ChaosScenarioHandler();

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("chaos.scenario.list")) {
            SqlCatalog.loadText("chaos", Files.readString(
                    Path.of("app/modules/chaos/sql/chaos.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("chaos-scenario-update-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("chaos.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/chaos/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void fresh() {
        db.execute("delete from chaos_scenario_target");
        db.execute("delete from chaos_scenario");
        db.execute("delete from chaos_fault_template");
        db.execute("insert into chaos_fault_template (fault_type, fault_name) values ('pod-kill', 'Pod 杀')");
    }

    private ScriptContext context(String method, Long id, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = new LinkedHashMap<>();
        if (id != null) {
            request.pathVars.put("id", String.valueOf(id));
        }
        request.body = body == null ? new LinkedHashMap<>() : new LinkedHashMap<>(body);
        ctx.request = request;
        ctx.project = Map.of("id", 7L);
        ctx.workType = "chaos";
        return ctx;
    }

    private long create(String name) {
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) ((Map<?, ?>) handler.handle(context("POST", null,
                Map.of("name", name, "faultType", "pod-kill", "targetType", "pod",
                        "targetIds", "1,2", "steadyState", "全部 Pod Ready")))).get("data");
        return ((Number) data.get("id")).longValue();
    }

    private static int code(Object envelope) {
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }

    @Test
    void updateValidatesAllGuards() {
        long id = create("基线场景");
        create("别的场景");
        // 七道校验逐条（132 / 135 / 139·142 / 146 / 150 / 154 / 159）
        assertEquals(1001, code(handler.handle(context("PUT", id, Map.of("faultType", "pod-kill",
                "targetType", "pod", "targetIds", "1", "steadyState", "s")))), "名称缺失");
        assertEquals(1005, code(handler.handle(context("PUT", id, Map.of("name", "别的场景",
                "faultType", "pod-kill", "targetType", "pod", "targetIds", "1", "steadyState", "s")))),
                "撞别的场景名 → 1005（excludeId 排除自己）");
        assertEquals(1001, code(handler.handle(context("PUT", id, Map.of("name", "改名",
                "targetType", "pod", "targetIds", "1", "steadyState", "s")))), "故障类型缺失");
        assertEquals(1001, code(handler.handle(context("PUT", id, Map.of("name", "改名",
                "faultType", "no-such-type", "targetType", "pod", "targetIds", "1", "steadyState", "s")))),
                "故障类型不在模板库");
        assertEquals(1001, code(handler.handle(context("PUT", id, Map.of("name", "改名",
                "faultType", "pod-kill", "targetIds", "1", "steadyState", "s")))), "目标类型缺失");
        assertEquals(1001, code(handler.handle(context("PUT", id, Map.of("name", "改名",
                "faultType", "pod-kill", "targetType", "pod", "steadyState", "s")))), "目标缺失");
        assertEquals(1001, code(handler.handle(context("PUT", id, Map.of("name", "改名",
                "faultType", "pod-kill", "targetType", "pod", "targetIds", "1")))), "稳态假设缺失");
        assertEquals(1001, code(handler.handle(context("PUT", id, Map.of("name", "改名",
                "faultType", "pod-kill", "targetType", "pod", "targetIds", "1", "steadyState", "s",
                "blastRadius", 0)))), "爆炸半径 < 1");
    }

    @Test
    void updateReplacesTargetsSkippingMalformedRows() {
        long id = create("目标替换场景");
        Map<String, Object> body = Map.of(
                "name", "目标替换场景",
                "faultType", "pod-kill",
                "targetType", "pod",
                "targetIds", "1,2,3",
                "steadyState", "全部 Pod Ready",
                // 三行目标：合法 + 空类型（跳过）+ 字符串 id（要能解析）
                "targets", List.of(
                        Map.of("targetType", "pod", "targetId", 11, "targetName", "数字 id"),
                        Map.of("targetType", "", "targetId", 12),
                        Map.of("targetType", "pod", "targetId", "33", "targetName", "字符串 id")));
        assertEquals(0, code(handler.handle(context("PUT", id, body))), "整体替换成功");
        @SuppressWarnings("unchecked")
        Map<String, Object> detail = (Map<String, Object>) ((Map<?, ?>) handler.handle(
                context("GET", id, null))).get("data");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> targets = (List<Map<String, Object>>) detail.get("targets");
        assertEquals(2, targets.size(), "空目标类型的行被跳过，合法两行保留");
        assertTrue(targets.stream().anyMatch(t -> ((Number) t.get("targetId")).longValue() == 33L),
                "字符串数字 id 解析落库");
    }
}
