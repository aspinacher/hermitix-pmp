package com.bb_docs.hermitix.orbit.defect;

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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 缺陷统计 {@link DefectStatistics}（`GET .../defects/statistics`）：真 SQLite（插件 `defect`）+ 真 SQL 目录。
 *
 * <p>钉一件事：口径**只覆盖当前工作空间**（project_id + work_type）且**排除软删**——
 * 别的项目 / 别的工种 / 已软删的都不该进数；按状态与按严重程度各归一组。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DefectStatisticsTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.statistics.count")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-stat-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("defect.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/defect/db/migration/V1__defect_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from m11_defect");
    }

    @Test
    @SuppressWarnings("unchecked")
    void countsOnlyCurrentScopeAndExcludesDeleted() {
        // 本工作空间 3 条：NEW×2（一般×2）、ASSIGNED×1（严重×1）
        addDefect(PROJECT, TYPE, "NEW", "一般", 0);
        addDefect(PROJECT, TYPE, "NEW", "一般", 0);
        addDefect(PROJECT, TYPE, "ASSIGNED", "严重", 0);
        // 干扰项：别的项目 / 别的工种 / 已软删——都不该进数
        addDefect(2L, TYPE, "NEW", "一般", 0);
        addDefect(PROJECT, "other", "NEW", "一般", 0);
        addDefect(PROJECT, TYPE, "CLOSED", "一般", 1);

        Map<String, Object> out = data(statistics());
        assertEquals(3L, ((Number) out.get("total")).longValue(), "只数本工作空间且未删的");

        Map<String, Number> byStatus = tally((List<Map<String, Object>>) out.get("byStatus"), "status");
        assertEquals(2, byStatus.get("NEW").intValue());
        assertEquals(1, byStatus.get("ASSIGNED").intValue());

        Map<String, Number> bySeverity = tally((List<Map<String, Object>>) out.get("bySeverity"), "severity");
        assertEquals(2, bySeverity.get("一般").intValue());
        assertEquals(1, bySeverity.get("严重").intValue());
    }

    @Test
    void emptyScopeGivesZeroAndEmptyGroups() {
        Map<String, Object> out = data(statistics());
        assertEquals(0L, ((Number) out.get("total")).longValue());
        assertTrue(((List<?>) out.get("byStatus")).isEmpty());
        assertTrue(((List<?>) out.get("bySeverity")).isEmpty());
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Map<String, Number> tally(List<Map<String, Object>> rows, String key) {
        Map<String, Number> result = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            result.put(String.valueOf(row.get(key)), (Number) row.get("count"));
        }
        return result;
    }

    private static void addDefect(long projectId, String workType, String status, String severity, int deleted) {
        db.insert("insert into m11_defect (project_id, work_type, title, severity, status, is_deleted,"
                        + " create_time, update_time) values (?, ?, '2026-01-01 00:00:00', ?, ?, ?, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                Arrays.asList(projectId, workType, severity, status, deleted));
    }

    private static Object statistics() {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars = new LinkedHashMap<>();
        request.params = new LinkedHashMap<>();
        request.body = new LinkedHashMap<>();
        ctx.request = request;
        return new DefectStatistics().handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }
}
