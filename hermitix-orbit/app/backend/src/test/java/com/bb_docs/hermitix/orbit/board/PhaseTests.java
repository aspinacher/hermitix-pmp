package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.TestTemp;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **项目阶段**（PMP 五大过程组的载体，T-8）：默认模板种子 / 同名拒绝 / 排序 /
 * 软删释放唯一键 / 脏状态归一。
 *
 * <p>用**真 SQLite + 真处理器 + 真 SQL 目录**跑（与 {@code ProjectBoardIoTests} 同法）——
 * 阶段是内核之外第一个「按项目自定义顺序」的域，排序与幂等种子必须钉住。</p>
 *
 * @author aspinacher
 * @since 2026-10-17
 */
class PhaseTests {

    private static final long PROJECT = 1L;
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.phase.listByProject")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("phase-test");
        com.bb_docs.hermitix.orbit.config.PlatformConfig config =
                new com.bb_docs.hermitix.orbit.config.PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("phase.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from pm_phase");
    }

    private static ScriptContext ctx(String method, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        project.put("name", "支付服务");
        context.project = project;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return context;
    }

    @SuppressWarnings("unchecked")
    private static Object handle(ScriptContext context) {
        return new PhaseList().handle(context);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> ok(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listRows() {
        // 列表接口的 data 直接是**数组**（ops / ops_node 同款形状），不是 {list:[…]}
        Object envelope = handle(ctx("GET", null));
        Object data = ((Map<String, Object>) envelope).get("data");
        return data instanceof List ? (List<Map<String, Object>>) data : List.of();
    }

    @Test
    void firstReadSeedsDefaultPhases() {
        List<Map<String, Object>> rows = listRows();
        assertEquals(4, rows.size(), "首次读取应种入四个默认阶段：" + rows);
        assertEquals("启动", rows.get(0).get("name"));
        assertEquals("收尾", rows.get(3).get("name"));
        // 顺序单调递增：横向阶段条按 orderIndex 渲染
        for (int i = 1; i < rows.size(); i++) {
            long prev = ((Number) rows.get(i - 1).get("orderIndex")).longValue();
            long now = ((Number) rows.get(i).get("orderIndex")).longValue();
            assertEquals(prev + 1, now, "orderIndex 应连续递增");
        }
    }

    @Test
    void seedingIsIdempotent() {
        listRows();
        List<Map<String, Object>> second = listRows();
        assertEquals(4, second.size(), "再读一次不该重复种子");
    }

    @Test
    void duplicateNameIsRejected() {
        listRows();   // 先种子，制造一个已存在的「启动」
        Object created = handle(ctx("POST", new LinkedHashMap<>(Map.of("name", "启动"))));
        assertEquals(1005, ((Map<String, Object>) created).get("code"), "同名阶段应被拒绝：" + created);
    }

    @Test
    void blankNameIsRejected() {
        Object created = handle(ctx("POST", new LinkedHashMap<>(Map.of("name", " "))));
        assertEquals(1001, ((Map<String, Object>) created).get("code"), "空名应被拒绝：" + created);
    }

    @Test
    void newPhaseAppendsAtTheEnd() {
        listRows();
        long id = ((Number) ok(handle(ctx("POST",
                new LinkedHashMap<>(Map.of("name", "验收"))))).get("id")).longValue();
        List<Map<String, Object>> rows = listRows();
        assertEquals(5, rows.size());
        Map<String, Object> last = rows.get(rows.size() - 1);
        assertEquals(id, ((Number) last.get("id")).longValue(), "新阶段应排到最后");
        // 种子给出 0/1/2/3 四个，新阶段 = maxOrder + 1 = 4
        assertEquals(4, ((Number) last.get("orderIndex")).intValue());
    }

    @Test
    void deleteReleasesTheNameForReuse() {
        listRows();
        List<Map<String, Object>> rows = listRows();
        long id = ((Number) rows.get(0).get("id")).longValue();
        String name = String.valueOf(rows.get(0).get("name"));

        ScriptContext del = ctx("DELETE", null);
        del.request.pathVars.put("id", String.valueOf(id));
        new PhaseItem().handle(del);

        // 删掉的名字**必须能再用**：唯一键 (project_id, name) 不含 is_deleted，
        // 软删不改 name 的话这一步会撞 1005（内核 system/project 同款问题的教训）。
        Object recreated = handle(ctx("POST", new LinkedHashMap<>(Map.of("name", name))));
        assertEquals(0, ((Map<String, Object>) recreated).get("code"), "删掉的阶段名应可重建：" + recreated);
    }

    @Test
    void missingPhaseReturns404Envelope() {
        ScriptContext get = ctx("GET", null);
        get.request.pathVars.put("id", "999999");
        assertEquals(1004, ((Map<String, Object>) new PhaseItem().handle(get)).get("code"));
    }

    @Test
    void updateCanRenameWithoutCollidingWithItself() {
        listRows();
        long id = ((Number) listRows().get(0).get("id")).longValue();

        ScriptContext put = ctx("PUT", new LinkedHashMap<>(Map.of(
                "name", "启动（改）", "orderIndex", 2, "status", "ACTIVE")));
        put.request.pathVars.put("id", String.valueOf(id));
        new PhaseItem().handle(put);

        // 再存一次同名（不改名只改顺序）不应被自己的名字挡住
        ScriptContext put2 = ctx("PUT", new LinkedHashMap<>(Map.of(
                "name", "启动（改）", "orderIndex", 0, "status", "DONE")));
        put2.request.pathVars.put("id", String.valueOf(id));
        Object again = new PhaseItem().handle(put2);
        assertEquals(0, ((Map<String, Object>) again).get("code"), "同名更新不该撞自己：" + again);
    }

    @Test
    void illegalStatusFallsBackToPending() {
        listRows();
        long id = ((Number) listRows().get(0).get("id")).longValue();
        ScriptContext put = ctx("PUT", new LinkedHashMap<>(Map.of(
                "name", "启动", "orderIndex", 0, "status", "RUNNING_OUT_OF_SPACE")));
        put.request.pathVars.put("id", String.valueOf(id));
        new PhaseItem().handle(put);

        Map<String, Object> row = db.one(
                "select status from pm_phase where id = ?", List.of(id));
        assertEquals("PENDING", row.get("status"), "非法状态应归 PENDING");
    }

    @Test
    void updateOfMissingPhaseReturns404() {
        ScriptContext put = ctx("PUT", new LinkedHashMap<>(Map.of("name", "x")));
        put.request.pathVars.put("id", "999999");
        assertEquals(1004, ((Map<String, Object>) new PhaseItem().handle(put)).get("code"));
    }

    @Test
    void phasesAreScopedToProject() {
        listRows();
        // 另一个项目读：不该看到第 1 个项目的阶段，且会种子自己的默认模板
        ScriptContext other = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", 99L);
        project.put("name", "别的项目");
        other.project = project;
        other.request = new ServerRequest();
        other.request.method = "GET";
        other.request.body = new LinkedHashMap<>();
        new PhaseList().handle(other);
        long otherCount = ((Number) db.one(
                "select count(*) as c from pm_phase where project_id = ? and is_deleted = 0",
                List.of(99L)).get("c")).longValue();
        assertEquals(4, otherCount, "新项目应种子自己的四个阶段");
        // 作用域隔离：两个项目**各有**四个同名阶段，但 id 不相交——
        // 这才是「数据按项目隔离」的断言口径（按 name 查必然两边都命中，说明不了隔离）。
        List<Long> mine = new java.util.ArrayList<>();
        for (Map<String, Object> row : listRows()) {
            mine.add(((Number) row.get("id")).longValue());
        }
        List<Long> theirs = new java.util.ArrayList<>();
        for (Map<String, Object> row : (List<Map<String, Object>>) ((Map<String, Object>) new PhaseList().handle(other)).get("data")) {
            theirs.add(((Number) row.get("id")).longValue());
        }
        assertEquals(4, mine.size());
        assertEquals(4, theirs.size());
        assertTrue(mine.stream().noneMatch(theirs::contains), "两个项目的阶段 id 不该相交");
    }

    // ---------- 推进 / 回退（PhaseAdvance）----------

    /** 造一个「对某阶段执行 advance/rollback」的上下文：path 让处理器认出方向。 */
    private static ScriptContext phaseAction(long id, String action) {
        ScriptContext context = ctx("POST", new LinkedHashMap<>());
        context.request.pathVars.put("id", String.valueOf(id));
        context.request.path = "/api/v1/projects/pay/functional/phases/" + id + "/" + action;
        return context;
    }

    private static Map<String, Object> phaseRow(long id) {
        return db.one("select status, actual_start as \"actualStart\", actual_end as \"actualEnd\""
                + " from pm_phase where id = ?", List.of(id));
    }

    @Test
    void advanceMarksCurrentDoneAndNextActive() {
        List<Map<String, Object>> rows = listRows();
        long start = ((Number) rows.get(0).get("id")).longValue();
        long plan = ((Number) rows.get(1).get("id")).longValue();

        Map<String, Object> data = ok(new PhaseAdvance().handle(phaseAction(start, "advance")));
        assertEquals("DONE", data.get("status"));
        assertEquals(plan, ((Number) data.get("nextId")).longValue(), "推进应点名后继阶段");
        assertEquals("DONE", phaseRow(start).get("status"));
        assertNotNull(phaseRow(start).get("actualEnd"), "推进应补实际完成时间");
        assertEquals("ACTIVE", phaseRow(plan).get("status"));
        assertNotNull(phaseRow(plan).get("actualStart"), "后继阶段应记实际开始时间");
    }

    @Test
    void advanceOnLastPhaseHasNoNext() {
        List<Map<String, Object>> rows = listRows();
        long last = ((Number) rows.get(rows.size() - 1).get("id")).longValue();
        Map<String, Object> data = ok(new PhaseAdvance().handle(phaseAction(last, "advance")));
        assertEquals("DONE", data.get("status"));
        assertNull(data.get("nextId"), "最后一段推进后没有后继");
    }

    @Test
    void advancingAnAlreadyDonePhaseIsRejected() {
        List<Map<String, Object>> rows = listRows();
        long start = ((Number) rows.get(0).get("id")).longValue();
        new PhaseAdvance().handle(phaseAction(start, "advance"));
        Object again = new PhaseAdvance().handle(phaseAction(start, "advance"));
        assertEquals(1005, ((Map<String, Object>) again).get("code"), "重复推进应被拒绝：" + again);
    }

    @Test
    void rollbackUndoesAdvance() {
        List<Map<String, Object>> rows = listRows();
        long start = ((Number) rows.get(0).get("id")).longValue();
        long plan = ((Number) rows.get(1).get("id")).longValue();
        new PhaseAdvance().handle(phaseAction(start, "advance"));

        Map<String, Object> data = ok(new PhaseAdvance().handle(phaseAction(start, "rollback")));
        assertEquals("ACTIVE", data.get("status"));
        assertEquals("ACTIVE", phaseRow(start).get("status"));
        assertNull(phaseRow(start).get("actualEnd"), "回退应清掉刚写的实际完成时间");
        assertEquals("PENDING", phaseRow(plan).get("status"));
        assertNull(phaseRow(plan).get("actualStart"), "回退应清掉后继的实际开始");
    }

    @Test
    void rollbackOnNotDonePhaseIsRejected() {
        List<Map<String, Object>> rows = listRows();
        long start = ((Number) rows.get(0).get("id")).longValue();
        Object rejected = new PhaseAdvance().handle(phaseAction(start, "rollback"));
        assertEquals(1005, ((Map<String, Object>) rejected).get("code"), "未完成的阶段不该能回退：" + rejected);
    }

    @Test
    void advanceOfMissingPhaseReturns404() {
        Object envelope = new PhaseAdvance().handle(phaseAction(999999, "advance"));
        assertEquals(1004, ((Map<String, Object>) envelope).get("code"));
    }
}
