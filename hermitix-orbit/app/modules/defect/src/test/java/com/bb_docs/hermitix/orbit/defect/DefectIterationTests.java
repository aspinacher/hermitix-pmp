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
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 缺陷的迭代归属（{@link DefectIterations} 列表 + {@link DefectIteration} 批量设置 / 清除）：
 * 真 SQLite（内核 `sys_project_iteration` + 插件 `defect`）+ 真 SQL 目录，直调 handler。
 *
 * <p>钉四件事：迭代列表只回**当前项目**、未删除的，排序「有开始日期的在前、日期倒序」；
 * 归属是批量设置——只对**本工作类型 + 本项目**的缺陷生效（其余静默跳过，按 `updated` 计数体现）；
 * `iterationId` 为空（缺省 / 空串）即**清除归属**；迭代必须属于本项目，否则 1004。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DefectIterationTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.iterations.list")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-iteration-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("defect.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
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
        db.execute("delete from sys_project_iteration");
    }

    @Test
    void iterationsListOnlyProjectAndOrdered() {
        iteration(1, "草稿迭代", null, "PLANNED");
        iteration(1, "早迭代", "2026-01-01", "ACTIVE");
        iteration(1, "晚迭代", "2026-06-01", "ACTIVE");
        iteration(1, "已删迭代", "2026-07-01", "ACTIVE");
        db.execute("update sys_project_iteration set is_deleted = 1 where name = '已删迭代'");
        iteration(2, "别项目的", "2026-05-01", "ACTIVE");

        List<Map<String, Object>> rows = rows(new DefectIterations().handle(ctx(Map.of())));
        assertEquals(3, rows.size(), "只当前项目、未删除");
        assertEquals("晚迭代", rows.get(0).get("name"), "有开始日期的在前、日期倒序");
        assertEquals("早迭代", rows.get(1).get("name"));
        assertEquals("草稿迭代", rows.get(2).get("name"), "无开始日期的排最后");
    }

    @Test
    void setThenClearIterationInBatch() {
        Long it = iteration(1, "2026 Q1", "2026-01-01", "ACTIVE");
        long d1 = defect(PROJECT, TYPE, "甲", "NEW");
        long d2 = defect(PROJECT, TYPE, "乙", "NEW");

        assertEquals(2, updated(new DefectIteration().handle(ctx(body(it, List.of(d1, d2))))));
        assertEquals(it, iterationOf(d1));
        assertEquals(it, iterationOf(d2));

        Map<String, Object> clear = new LinkedHashMap<>();
        clear.put("defectIds", List.of(d1));
        assertEquals(1, updated(new DefectIteration().handle(ctx(clear))), "缺 iterationId 即清除");
        assertNull(iterationOf(d1), "归属清空");
        assertEquals(it, iterationOf(d2), "未列入的不动");

        assertEquals(1, updated(new DefectIteration().handle(ctx(body("", List.of(d2))))),
                "空串 iterationId 也按清除处理");
        assertNull(iterationOf(d2));
    }

    @Test
    void rejectsUnknownOrForeignIterationAndEmptyIds() {
        long foreign = iteration(2, "别项目迭代", "2026-01-01", "ACTIVE");
        long d = defect(PROJECT, TYPE, "甲", "NEW");

        assertEquals(1004, code(new DefectIteration().handle(ctx(body(999999L, List.of(d))))), "迭代不存在");
        assertEquals(1004, code(new DefectIteration().handle(ctx(body(foreign, List.of(d))))),
                "迭代不属于本项目");
        assertEquals(1001, code(new DefectIteration().handle(ctx(Map.of()))), "缺 defectIds");
        assertEquals(1001, code(new DefectIteration().handle(ctx(body(null, List.of())))), "空 defectIds");
    }

    @Test
    void skipsDefectsOfOtherWorkTypeOrProject() {
        Long it = iteration(1, "2026 Q1", "2026-01-01", "ACTIVE");
        long mine = defect(PROJECT, TYPE, "本类型", "NEW");
        long otherType = defect(PROJECT, "api", "别类型", "NEW");
        long otherProject = defect(2, TYPE, "别项目", "NEW");

        assertEquals(1, updated(new DefectIteration().handle(
                        ctx(body(it, List.of(mine, otherType, otherProject))))),
                "只对本项目 + 本工作类型的缺陷生效");
        assertEquals(it, iterationOf(mine));
        assertNull(iterationOf(otherType));
        assertNull(iterationOf(otherProject));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long iteration(long projectId, String name, String startDate, String status) {
        return db.insert("insert into sys_project_iteration (project_id, name, start_date, status, is_deleted,"
                        + " create_time, update_time) values (?, ?, ?, ?, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                Arrays.asList(projectId, name, startDate, status));
    }

    private static long defect(long projectId, String workType, String title, String status) {
        return db.insert("insert into m11_defect (project_id, work_type, title, severity, status, is_deleted,"
                        + " create_time, update_time) values (?, ?, ?, '一般', ?, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                Arrays.asList(projectId, workType, title, status));
    }

    private static Map<String, Object> body(Object iterationId, List<Long> defectIds) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("iterationId", iterationId);
        body.put("defectIds", defectIds);
        return body;
    }

    private static Long iterationOf(long defectId) {
        Map<String, Object> row = db.one("select iteration_id as i from m11_defect where id = ?", List.of(defectId));
        Object value = row == null ? null : row.get("i");
        return value == null ? null : ((Number) value).longValue();
    }

    private static int updated(Object raw) {
        return ((Number) data(raw).get("updated")).intValue();
    }

    private static ScriptContext ctx(Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.params = new LinkedHashMap<>();
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
