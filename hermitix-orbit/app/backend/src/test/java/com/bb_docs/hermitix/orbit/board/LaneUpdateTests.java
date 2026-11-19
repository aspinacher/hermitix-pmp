package com.bb_docs.hermitix.orbit.board;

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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 更新阶段（{@link LaneUpdate}）的**处理器层**用例：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉住两条「恰好一个 Done 阶段」的不变量——**新增第二个 Done**（1006）与**取消唯一的 Done**（1006）；
 * 以及「未提交的字段保留原值」（orderIndex / wipLimit / color 只在 body 里出现才覆盖）。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class LaneUpdateTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";

    private static Database database;
    private static DataAccess db;
    private static long todoLane;
    private static long doingLane;
    private static long doneLane;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.lane.getDetail")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("lane-update-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("lu.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/project-board/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshScope() {
        db.execute("delete from pm_lane");
        todoLane = insertLane("待处理", 0, 0);
        doingLane = insertLane("处理中", 0, 1);
        doneLane = insertLane("已完成", 1, 2);
    }

    @Test
    void laneIdMustBeNumeric() {
        ApiException error = assertThrows(ApiException.class,
                () -> call("abc", Map.of("name", "新名")));
        assertEquals(1001, error.getCode(), "路径参数非数字 → 1001");
    }

    @Test
    void missingLaneRejected() {
        assertEquals(1004, code(call("9999", Map.of("name", "新名"))), "阶段不存在 → 1004");
    }

    @Test
    void blankNameRejected() {
        assertEquals(1001, code(call(String.valueOf(todoLane), Map.of("name", "   "))), "空名 → 1001");
    }

    @Test
    void addingSecondDoneRejected() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "待处理");
        body.put("isDone", true);

        assertEquals(1006, code(call(String.valueOf(todoLane), body)), "已有别的 Done → 1006");
        assertEquals(0, isDone(todoLane), "拒绝时不许改");
    }

    @Test
    void removingOnlyDoneRejected() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "已完成");
        body.put("isDone", false);

        assertEquals(1006, code(call(String.valueOf(doneLane), body)), "取消唯一 Done → 1006");
        assertEquals(1, isDone(doneLane), "拒绝时不许改");
    }

    @Test
    void renamingKeepsUnsubmittedFields() {
        ctxSeed(todoLane, 5, "#abcdef");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "待办（改名）");
        Map<String, Object> out = data(call(String.valueOf(todoLane), body));

        assertEquals("待办（改名）", out.get("name"));
        assertFalse((Boolean) out.get("isDone"), "未提交 isDone → 保留原值");
        assertEquals(0, ((Number) out.get("orderIndex")).intValue(), "未提交 orderIndex → 保留原值");
        assertEquals(5, ((Number) out.get("wipLimit")).intValue(), "未提交 wipLimit → 保留原值");
        assertEquals("#abcdef", out.get("color"), "未提交 color → 保留原值");
    }

    @Test
    void submittedFieldsOverrideAndNullColorClearsIt() {
        ctxSeed(doingLane, 5, "#abcdef");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "处理中");
        body.put("orderIndex", 9);
        body.put("wipLimit", 3);
        body.put("color", null);
        Map<String, Object> out = data(call(String.valueOf(doingLane), body));

        assertEquals(9, ((Number) out.get("orderIndex")).intValue(), "提交 orderIndex → 覆盖");
        assertEquals(3, ((Number) out.get("wipLimit")).intValue(), "提交 wipLimit → 覆盖");
        assertNull(out.get("color"), "显式提交 null → 清空颜色");
        assertEquals(9, orderIndexOf(doingLane));
    }

    @Test
    void wipLimitAcceptsNullAndNonNumericBecomesNull() {
        ctxSeed(doingLane, 5, "#abcdef");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "处理中");
        body.put("wipLimit", "abc");
        Map<String, Object> out = data(call(String.valueOf(doingLane), body));

        assertNull(out.get("wipLimit"), "非数字 wipLimit → 置空（不报错）");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void ctxSeed(long laneId, int wipLimit, String color) {
        db.execute("update pm_lane set wip_limit = ?, color = ? where id = ?",
                Arrays.asList(wipLimit, color, laneId));
    }

    private static Object call(String laneId, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "PUT";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("laneId", laneId);
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return new LaneUpdate().handle(ctx);
    }

    private static long insertLane(String name, int isDone, int orderIndex) {
        return db.insert("insert into pm_lane"
                        + " (project_id, work_type, name, is_done, order_index, color, create_time, update_time)"
                        + " values (?, ?, ?, ?, ?, '#1890ff', '2026-11-06 10:00:00', '2026-11-06 10:00:00')",
                Arrays.asList(PROJECT, TYPE, name, isDone, orderIndex));
    }

    private static int isDone(long laneId) {
        return ((Number) db.one("select is_done as d from pm_lane where id = ?", List.of(laneId)).get("d")).intValue();
    }

    private static int orderIndexOf(long laneId) {
        return ((Number) db.one("select order_index as o from pm_lane where id = ?", List.of(laneId)).get("o")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> envelope(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = envelope(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) envelope(raw).get("data");
    }
}
