package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工作类型取值集（S-86 P0）：幂等种子（含禁用行计数——清空不复活）、清单按 enabled 过滤、
 * 查表可用性判断。真 SQLite + 真 SQL 目录（db/sql/kernel.sql）。
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class WorkTypesTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("sys.workType.listEnabled")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("work-type-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("wt.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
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
    void fresh() {
        db.execute("delete from sys_work_type");
    }

    @Test
    void seedsBuiltinEightOnce() {
        assertEquals(8, WorkTypes.list(db).size(), "首次读种出内置八项");
        assertEquals(8, WorkTypes.list(db).size(), "再读不重复种");
        assertEquals(8, ((Number) db.one(SqlCatalog.sql("sys.workType.countAll"), List.of()).get("c")).intValue());
    }

    @Test
    void enabledFilterHidesDisabledTypes() {
        WorkTypes.list(db);
        db.execute("update sys_work_type set enabled = 0 where code = 'chaos'");
        List<Map<String, Object>> rows = WorkTypes.list(db);
        assertEquals(7, rows.size(), "禁用的不出现");
        assertTrue(rows.stream().noneMatch((row) -> "chaos".equals(row.get("code"))));
        assertEquals(Boolean.TRUE, WorkTypes.isEnabled(db, "functional"));
        assertEquals(Boolean.FALSE, WorkTypes.isEnabled(db, "chaos"), "存在但禁用 ⇒ 不可用");
        assertEquals(Boolean.FALSE, WorkTypes.isEnabled(db, "nope"), "不存在 ⇒ 不可用");
    }

    @Test
    void disabledRowsSuppressReseed() {
        WorkTypes.list(db);
        // 先禁用一行再删启用行：只剩禁用行时计数含禁用 ⇒ 不补种（S-203 同判据），可用清单为空
        db.execute("update sys_work_type set enabled = 0 where code = 'chaos'");
        db.execute("delete from sys_work_type where enabled = 1");
        assertEquals(0, WorkTypes.list(db).size());
        assertEquals(1, ((Number) db.one(SqlCatalog.sql("sys.workType.countAll"), List.of()).get("c")).intValue(),
                "禁用行仍在 ⇒ 不补种");
    }
}
