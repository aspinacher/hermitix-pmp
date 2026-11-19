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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 引擎组件清单（S-273-P1/P2）：按 domain+unitCode 取「本单元 ∪ 平台共享」合并视图。
 *
 * <p>钉住两件容易回归的事：① 参数个数必须与 SQL 占位符一致（S-304：曾传 3 参而语句只有 1 个
 * {@code ?}，按下标顺序绑定会抛错 → 接口 500）；② 三条入参路径的取值口径——
 * {@code unitCode} 显式（转小写）、{@code engineCode} 兼容回退、缺省 domain=PERF。</p>
 *
 * @author aspinacher
 * @since 2026-11-17
 */
class EngineComponentListTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.engineComponent.listByUnit")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("engine-component-list-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ecl.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void fresh() {
        db.execute("delete from deploy_component", List.of());
    }

    private static void seed(String engineCode, String roleCode, String roleName) {
        db.execute(
                "insert into deploy_component(engine_code, role_code, role_name, is_execution, deploy_kind, requires, pack_refs, defaults_json, capabilities)"
                        + " values(?, ?, ?, ?, 'process', '', '', null, '')",
                List.of(engineCode, roleCode, roleName, 1));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> call(Map<String, String> params) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.path = "/api/v1/perf-engines/components";
        request.pathVars = new LinkedHashMap<>();
        request.params = new LinkedHashMap<>(params);
        ctx.request = request;
        Object raw = new EngineComponentList().handle(ctx);
        Map<String, Object> env = (Map<String, Object>) raw;
        return (List<Map<String, Object>>) env.get("data");
    }

    @Test
    void 单元与平台共享合并视图() {
        seed("jmeter", "controller", "控制机");
        seed("", "platform", "平台共享");

        List<Map<String, Object>> rows = call(Map.of("domain", "PERF", "unitCode", "JMeter"));

        assertEquals(2, rows.size(), "本单元 + 平台共享都应出现");
        assertTrue(rows.stream().anyMatch(r -> "controller".equals(r.get("roleCode"))), "本单元组件在列");
        assertTrue(rows.stream().anyMatch(r -> "platform".equals(r.get("roleCode"))), "平台共享组件在列");
    }

    @Test
    void 缺省domain取PERF且unitCode转小写() {
        seed("jmeter", "controller", "控制机");
        seed("other", "x", "别的单元");

        List<Map<String, Object>> rows = call(Map.of("unitCode", "  JMeter  "));

        assertEquals(1, rows.size(), "只应返回 JMeter 单元 + 平台共享（此处无平台共享）");
        assertEquals("controller", rows.get(0).get("roleCode"));
    }

    @Test
    void engineCode兼容回退() {
        seed("jmeter", "controller", "控制机");

        List<Map<String, Object>> rows = call(Map.of("engineCode", "JMeter"));

        assertEquals(1, rows.size(), "旧参数 engineCode 应等效 unitCode");
        assertEquals("controller", rows.get(0).get("roleCode"));
    }

    @Test
    void 参数个数与占位符一致不抛错() {
        // S-304 回归钉子：曾传 3 参而语句只有 1 个 ?，按下标绑定直接抛错（接口 500）。
        seed("jmeter", "controller", "控制机");

        List<Map<String, Object>> rows = call(Map.of("domain", "PERF", "unitCode", "jmeter", "engineCode", "jmeter"));

        assertEquals(1, rows.size());
    }
}
