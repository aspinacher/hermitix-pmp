package com.bb_docs.hermitix.orbit.report;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 压测完成 → 报告中心（{@link PerfReportHandler}）：真 SQLite + 真 SQL 目录，直调事件处理器。
 *
 * <p>钉住「**只有完成回传才产报告**」这条判据（领取 / 进度 / 停止的事件也带 executionId，靠 `reportId` 区分）、
 * 三字段缺一不落库、同一执行**幂等**（重复回传 / 重放不叠加），以及数字字段的**宽松解析**
 * （数值与数字串都收，串解析不动就当 0 / 缺省）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class PerfReportHandlerTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("report.ingest.insert")) {
            SqlCatalog.loadText("report", Files.readString(
                    Path.of("app/plugins/delivery/sql/report/report.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("perf-report-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("report.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/delivery/db/migration/V203__report_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from report");
    }

    // ── 判据：不是「完成」就不产报告 ───────────────────────────────────

    @Test
    void ignoresEventsWithoutReportId() {
        // 领取 / 进度 / 停止的事件带 executionId 但不带 reportId
        new PerfReportHandler().handle(ctx(payload("executionId", "e-1", "projectId", 3L, "workType", "performance")));
        // 空 payload（ctx.payload 为 null）
        new PerfReportHandler().handle(ctx(null));
        assertEquals(0, count(), "非完成事件不产报告");
    }

    @Test
    void ignoresIncompleteCompletionPayload() {
        new PerfReportHandler().handle(ctx(payload("reportId", 9L)));                       // 缺项目/类型/执行号
        new PerfReportHandler().handle(ctx(payload("reportId", 9L, "projectId", 3L)));       // 缺类型/执行号
        new PerfReportHandler().handle(ctx(payload("reportId", 9L, "projectId", 3L, "workType", "performance")));
        assertEquals(0, count(), "三字段缺一不落库");
    }

    // ── 完成回传：字段映射 ─────────────────────────────────────────────

    @Test
    void writesReportFromCompletionPayload() {
        Map<String, Object> payload = payload("reportId", 9L);
        payload.put("projectId", 3L);
        payload.put("workType", "performance");
        payload.put("executionId", "e-100");
        payload.put("scenarioName", "下单压测");
        payload.put("totalSamples", 1000L);
        payload.put("errorRate", 0.05);
        payload.put("durationMs", 60_000L);
        new PerfReportHandler().handle(ctx(payload));

        Map<String, Object> row = db.one("select * from report", List.of());
        assertNotNull(row);
        assertEquals(3L, ((Number) row.get("project_id")).longValue());
        assertEquals("performance", row.get("work_type"));
        assertEquals("e-100", row.get("execution_id"));
        assertEquals("下单压测", row.get("plan_name"), "场景名落 plan_name");
        assertEquals("DONE", row.get("status"), "没给 status 缺省 DONE");
        assertEquals(1000L, ((Number) row.get("total")).longValue());
        assertEquals(950L, ((Number) row.get("passed")).longValue(), "通过数 = 总量 - 失败数");
        assertEquals(50L, ((Number) row.get("failed")).longValue(), "失败数 = round(错误率 × 总量)");
        assertEquals(0.95, ((Number) row.get("pass_rate")).doubleValue(), 1e-9, "通过率 = 1 - 错误率");
        assertEquals("PERF", row.get("trigger_type"), "报告来源标记为 PERF（订阅方不知道谁触发的）");
        assertEquals(60_000L, ((Number) row.get("duration_ms")).longValue());
    }

    @Test
    void sameExecutionIsNotReportedTwice() {
        Map<String, Object> payload = payload("reportId", 9L);
        payload.put("projectId", 3L);
        payload.put("workType", "performance");
        payload.put("executionId", "e-dup");
        payload.put("totalSamples", 10L);
        new PerfReportHandler().handle(ctx(payload));
        new PerfReportHandler().handle(ctx(copy(payload)));
        assertEquals(1, count(), "同一执行重复回传 / 重放事件不叠加");
    }

    @Test
    void acceptsStringNumbersAndHonorsGivenStatus() {
        Map<String, Object> payload = payload("reportId", 9L);
        payload.put("projectId", "3");          // 数字串也收
        payload.put("workType", "performance");
        payload.put("executionId", "e-str");
        payload.put("totalSamples", "200");
        payload.put("errorRate", "0.25");
        payload.put("status", "FAILED");
        new PerfReportHandler().handle(ctx(payload));

        Map<String, Object> row = db.one("select * from report", List.of());
        assertEquals(3L, ((Number) row.get("project_id")).longValue(), "数字串项目号应解析");
        assertEquals(200L, ((Number) row.get("total")).longValue());
        assertEquals(50L, ((Number) row.get("failed")).longValue());
        assertEquals("FAILED", row.get("status"), "给了 status 就用它");
    }

    @Test
    void toleratesUnparsableNumbersAndMissingScenario() {
        Map<String, Object> payload = payload("reportId", 9L);
        payload.put("projectId", 3L);
        payload.put("workType", "performance");
        payload.put("executionId", "e-bad");
        payload.put("totalSamples", "not-a-number");   // 解析不动 → 0
        payload.put("errorRate", "nope");              // 解析不动 → 0.0
        new PerfReportHandler().handle(ctx(payload));

        Map<String, Object> row = db.one("select * from report", List.of());
        assertEquals(0L, ((Number) row.get("total")).longValue());
        assertEquals(0L, ((Number) row.get("passed")).longValue());
        assertEquals(0L, ((Number) row.get("failed")).longValue());
        assertEquals(1.0, ((Number) row.get("pass_rate")).doubleValue(), 1e-9, "错误率解析不动按 0 → 通过率 1");
        assertNull(row.get("plan_name"), "没给场景名则为空");
        assertNull(row.get("duration_ms"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static ScriptContext ctx(Map<String, Object> payload) {
        ScriptContext context = new ScriptContext(db);
        context.payload = payload;
        return context;
    }

    private static Map<String, Object> payload(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    private static Map<String, Object> copy(Map<String, Object> source) {
        return new LinkedHashMap<>(source);
    }

    private static int count() {
        return ((Number) db.one("select count(*) as c from report", List.of()).get("c")).intValue();
    }
}
