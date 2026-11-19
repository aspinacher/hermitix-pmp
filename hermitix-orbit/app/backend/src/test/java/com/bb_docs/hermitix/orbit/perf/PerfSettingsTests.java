package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 性能插件的工作空间级设置——{@link PerfSettingsSave}（PUT）与 {@link PerfSettingsGet}（GET）成对测。
 *
 * <p>两者都落在平台基础配置 `sys_config`（运维在「基础配置」页也能看到、也能改），
 * 所以这里钉的是**读写闭环**：GET 没配时给内置默认（不改运行也拿得到值），PUT 落库后 GET 立刻反映；
 * PUT 是 **upsert**（同名覆盖，不越存越多行）；引擎 / JDK 版本、监控层级这三项**给了才写**
 * （不给不能把已有值抹成默认，否则改个白名单会顺手清掉运维配的版本清单）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class PerfSettingsTests {

    private static final String WORK_TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.config.update")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("perf-settings-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("settings.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // `sys_config` 就是这套外置机制的落点，在内核 schema 里
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from sys_config");
    }

    // ── Save（PUT） ─────────────────────────────────────────────────────

    @Test
    void absentWhitelistFallsBackToBuiltinAndIsPersisted() {
        Map<String, Object> out = data(save(Map.of()));

        assertEquals(JmxFormat.DEFAULT_WHITELIST, out.get("listenerWhitelist"), "没给就用内置白名单");
        assertEquals(JmxFormat.DEFAULT_WHITELIST, configValue(JmxFormat.WHITELIST_KEY),
                "落库的是解析时马上生效的那份");
    }

    @Test
    void givenWhitelistIsPersistedVerbatim() {
        Map<String, Object> out = data(save(Map.of("listenerWhitelist", "ViewResultsFullVisualizer,BackendListener")));

        assertEquals("ViewResultsFullVisualizer,BackendListener", out.get("listenerWhitelist"));
        assertEquals("ViewResultsFullVisualizer,BackendListener", configValue(JmxFormat.WHITELIST_KEY));
    }

    @Test
    void upsertOverwritesInsteadOfDuplicating() {
        save(Map.of("listenerWhitelist", "A"));
        save(Map.of("listenerWhitelist", "B"));

        assertEquals("B", configValue(JmxFormat.WHITELIST_KEY), "同名覆盖");
        assertEquals(1, rowCount(JmxFormat.WHITELIST_KEY), "不插新行");
    }

    @Test
    void optionalListsAreWrittenOnlyWhenGiven() {
        save(Map.of());
        assertNull(configValue(PerfSupport.JMETER_VERSIONS_KEY), "没给 jmeterVersions 就不写");
        assertNull(configValue(PerfSupport.JDK_VERSIONS_KEY), "没给 jdkVersions 就不写");
        assertNull(configValue(PerfSupport.MONITOR_LEVELS_KEY), "没给 monitorLevels 就不写");

        save(Map.of(
                "jmeterVersions", " jm-a , jm-b ",
                "jdkVersions", " jdk8 ",
                "monitorLevels", " 系统,主机 "));
        assertEquals("jm-a , jm-b", configValue(PerfSupport.JMETER_VERSIONS_KEY), "两端去空白后落库");
        assertEquals("jdk8", configValue(PerfSupport.JDK_VERSIONS_KEY));
        assertEquals("系统,主机", configValue(PerfSupport.MONITOR_LEVELS_KEY));
    }

    @Test
    void saveRequiresWorkType() {
        assertThrows(ApiException.class,
                () -> new PerfSettingsSave().handle(ctx(null, Map.of())),
                "挂在工作类型路径下的接口，必须带 workType");
    }

    // ── Get（GET） ──────────────────────────────────────────────────────

    @Test
    void returnsBuiltinDefaultsWhenNothingConfigured() {
        Map<String, Object> out = data(new PerfSettingsGet().handle(ctx(WORK_TYPE, Map.of())));

        assertEquals(JmxFormat.DEFAULT_WHITELIST, out.get("listenerWhitelist"));
        assertEquals(JmxFormat.DEFAULT_WHITELIST, out.get("defaultListenerWhitelist"), "同时回默认值供前端「恢复默认」");
        assertEquals(JmxFormat.WHITELIST_KEY, out.get("configKey"), "告诉前端这个键落在哪");
        assertEquals(PerfSupport.DEFAULT_JMETER_VERSIONS, out.get("jmeterVersions"));
        assertEquals(PerfSupport.DEFAULT_JDK_VERSIONS, out.get("jdkVersions"));
        assertEquals(PerfSupport.DEFAULT_MONITOR_LEVELS, out.get("monitorLevels"));
        assertEquals(PerfSupport.DEFAULT_ENGINES, out.get("defaultEngines"));
        assertFalse(((List<?>) out.get("engines")).isEmpty(), "引擎清单是数据驱动的，不能空");
    }

    @Test
    void reflectsStoredConfig() {
        setConfig(JmxFormat.WHITELIST_KEY, "BackendListener");
        setConfig(PerfSupport.JMETER_VERSIONS_KEY, "apache-jmeter-9");
        setConfig(PerfSupport.JDK_VERSIONS_KEY, "jdk21");
        setConfig(PerfSupport.MONITOR_LEVELS_KEY, "系统,服务");

        Map<String, Object> out = data(new PerfSettingsGet().handle(ctx(WORK_TYPE, Map.of())));

        assertEquals("BackendListener", out.get("listenerWhitelist"));
        assertEquals("apache-jmeter-9", out.get("jmeterVersions"));
        assertEquals("jdk21", out.get("jdkVersions"));
        assertEquals("系统,服务", out.get("monitorLevels"));
        assertEquals(JmxFormat.DEFAULT_WHITELIST, out.get("defaultListenerWhitelist"),
                "默认值不随配置变，始终是内置那份");
    }

    @Test
    void enginesFallBackWhenConfiguredBlank() {
        setConfig(PerfSupport.ENGINES_KEY, "   ");

        Map<String, Object> out = data(new PerfSettingsGet().handle(ctx(WORK_TYPE, Map.of())));

        assertFalse(((List<?>) out.get("engines")).isEmpty(), "空配置回落内置清单，别让下拉是空的");
    }

    @Test
    void getRequiresWorkType() {
        assertThrows(ApiException.class,
                () -> new PerfSettingsGet().handle(ctx(null, Map.of())));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object save(Map<String, Object> body) {
        return new PerfSettingsSave().handle(ctx(WORK_TYPE, body));
    }

    private static ScriptContext ctx(String workType, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ctx.workType = workType;
        ServerRequest request = new ServerRequest();
        request.method = "PUT";
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return ctx;
    }

    private static void setConfig(String key, String value) {
        db.execute("insert into sys_config (config_key, config_value) values (?, ?)", List.of(key, value));
    }

    private static String configValue(String key) {
        Map<String, Object> row = db.one(
                "select config_value as v from sys_config where config_key = ?", List.of(key));
        return row == null ? null : (String) row.get("v");
    }

    private static int rowCount(String key) {
        Map<String, Object> row = db.one(
                "select count(1) as c from sys_config where config_key = ?", List.of(key));
        return ((Number) row.get("c")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        Map<String, Object> envelope = (Map<String, Object>) raw;
        assertTrue(((Number) envelope.get("code")).intValue() == 0, "应当成功：" + envelope);
        return (Map<String, Object>) envelope.get("data");
    }
}
