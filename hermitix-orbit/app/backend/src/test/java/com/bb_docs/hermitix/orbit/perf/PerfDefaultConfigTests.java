package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 出厂默认值**可配置**（S-111）：`sys_config` 键 + Java 兜底（`PerfSupport.configText/configInt`）。
 *
 * <p>外置各键：默认**日志级别** `perf.log.level`、结果**聚合间隔** `perf.aggregate.sec`、
 * **监控拓扑层级标签清单** `perf.monitor.levels`（S-198）。
 * 钉住两件事——① 兜底可被 `sys_config` 压制（运维在「基础配置」页即改）；
 * ② **脏配置不被采纳**（白名单外的级别 / 非法整数一律回落默认），一个错配置不带偏运行。</p>
 */
class PerfDefaultConfigTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.config.value")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("perf-default-config-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("cfg.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // 内核表：`sys_config` 就是这套外置机制的落点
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

    private static ScriptContext ctx() {
        return new ScriptContext(db);
    }

    private static void setConfig(String key, String value) {
        db.execute("insert into sys_config (config_key, config_value) values (?, ?)", List.of(key, value));
    }

    // ---------- 默认日志级别：perf.log.level ----------

    @Test
    void unsetLogLevelFallsBackToBuiltinError() {
        assertEquals("ERROR", PerfSupport.defaultLogLevel(ctx()), "没配就回落内置 ERROR");
    }

    @Test
    void logLevelIsConfigurableAndCaseInsensitive() {
        setConfig(PerfSupport.LOG_LEVEL_KEY, "debug");
        assertEquals("DEBUG", PerfSupport.defaultLogLevel(ctx()), "配了就该生效，且归一成大写");
    }

    @Test
    void invalidLogLevelFallsBackToError() {
        setConfig(PerfSupport.LOG_LEVEL_KEY, "VERBOSE");
        assertEquals("ERROR", PerfSupport.defaultLogLevel(ctx()),
                "白名单外的值一律回落 ERROR——一个错配置不该把日志刷爆");
    }

    /** 归一化带 fallback：合法值取本身，其余（含 null）取 fallback。 */
    @Test
    void logLevelNormalizesWithFallback() {
        assertEquals("TRACE", PerfSupport.logLevel("trace", "ERROR"));
        assertEquals("WARN", PerfSupport.logLevel("  warn  ", "ERROR"), "去空白后仍认");
        assertEquals("WARN", PerfSupport.logLevel("BOGUS", "WARN"), "非法值取 fallback");
        assertEquals("WARN", PerfSupport.logLevel(null, "WARN"));
    }

    // ---------- 结果聚合间隔：perf.aggregate.sec ----------

    @Test
    void aggregateSecDefaultsAndIsConfigurable() {
        assertEquals(300, PerfSupport.configInt(ctx(), PerfSupport.AGGREGATE_SEC_KEY, 300));
        setConfig(PerfSupport.AGGREGATE_SEC_KEY, " 60 ");
        assertEquals(60, PerfSupport.configInt(ctx(), PerfSupport.AGGREGATE_SEC_KEY, 300),
                "配了就该生效（含去空白）");
    }

    @Test
    void invalidAggregateSecFallsBack() {
        setConfig(PerfSupport.AGGREGATE_SEC_KEY, "六十");
        assertEquals(300, PerfSupport.configInt(ctx(), PerfSupport.AGGREGATE_SEC_KEY, 300),
                "非法整数回落默认，不抛异常");
    }

    // ---------- 监控拓扑层级标签清单：perf.monitor.levels ----------

    @Test
    void monitorLevelsDefaultsAndIsConfigurable() {
        assertEquals(PerfSupport.DEFAULT_MONITOR_LEVELS,
                PerfSupport.configText(ctx(), PerfSupport.MONITOR_LEVELS_KEY, PerfSupport.DEFAULT_MONITOR_LEVELS),
                "没配就回落内置层级清单");
        setConfig(PerfSupport.MONITOR_LEVELS_KEY, "系统,服务,主机");
        assertEquals("系统,服务,主机",
                PerfSupport.configText(ctx(), PerfSupport.MONITOR_LEVELS_KEY, PerfSupport.DEFAULT_MONITOR_LEVELS),
                "配了就该生效（层级是自由文本，清单只是下拉候选）");
    }
}
