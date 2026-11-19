package com.bb_docs.hermitix.orbit.board;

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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 看板**导入**（{@link BoardImport#importBoard}）的业务语义：MERGE 复用阶段 / 追加卡片、忽略导入的 `isDone`；
 * REPLACE 先清空再导入、`isDone` 生效；空阶段名 / 空标题跳过、优先级缺省 MEDIUM。
 *
 * <p>用**真 SQLite + 真处理器 + 真 SQL 目录**跑（与 {@code PlanHookTests} / {@code ExecutionClaimTests} 同法）：
 * 不依赖 HTTP 层，直接构造 {@link ScriptContext} 调 {@code importBoard}。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
class BoardImportTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;
    private ScriptContext ctx;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.lane.exportList")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("board-import-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("board.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from pm_todo");
        db.execute("delete from pm_lane");
        ctx = new ScriptContext(db);
    }

    private static List<Map<String, Object>> lanes() {
        return db.list(SqlCatalog.sql("project-board.lane.exportList"), Arrays.asList(PROJECT, TYPE));
    }

    private static long todos() {
        Map<String, Object> row = db.one(
                "select count(*) as c from pm_todo where project_id = ? and work_type = ? and is_deleted = 0",
                Arrays.asList(PROJECT, TYPE));
        return ((Number) row.get("c")).longValue();
    }

    /** 造一个导入用的阶段（`titles` 为空字符串表示「空标题」）。 */
    private static Map<String, Object> lane(String name, boolean isDone, String... titles) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (String title : titles) {
            Map<String, Object> todo = new LinkedHashMap<>();
            todo.put("title", title);
            items.add(todo);
        }
        Map<String, Object> lane = new LinkedHashMap<>();
        lane.put("name", name);
        lane.put("isDone", isDone);
        lane.put("todos", items);
        return lane;
    }

    @Test
    void mergeReusesLaneByNameAndAppendsTodos() {
        Map<String, Object> first = BoardImport.importBoard(ctx, PROJECT, TYPE,
                List.of(lane("待办", true, "A", "B")), false);
        assertEquals(1, first.get("lanes"));
        assertEquals(2, first.get("todos"));

        // 再导入同名阶段：**复用**（仍 1 个阶段），卡片**追加**
        Map<String, Object> second = BoardImport.importBoard(ctx, PROJECT, TYPE,
                List.of(lane("待办", false, "C", "D")), false);
        assertEquals(1, second.get("lanes"));
        assertEquals(2, second.get("todos"));

        assertEquals(1, lanes().size(), "MERGE 不应新建第二个同名阶段");
        assertEquals(4, todos(), "MERGE 应追加卡片");
        assertFalse(BoardSupport.toBool(lanes().get(0).get("isDone")), "MERGE 忽略导入的 isDone");
    }

    @Test
    void replaceClearsThenHonorsIsDone() {
        BoardImport.importBoard(ctx, PROJECT, TYPE, List.of(lane("旧", false, "X")), false);
        assertEquals(1, todos());

        Map<String, Object> replaced = BoardImport.importBoard(ctx, PROJECT, TYPE,
                List.of(lane("Done", true, "Y")), true);
        assertEquals(1, replaced.get("lanes"));
        assertEquals(1, replaced.get("todos"));
        assertEquals(1, lanes().size());
        assertEquals("Done", lanes().get(0).get("name"));
        assertTrue(BoardSupport.toBool(lanes().get(0).get("isDone")), "REPLACE 让 isDone 生效");
        assertEquals(1, todos(), "REPLACE 应先清掉旧卡片");
    }

    @Test
    void skipsNamelessLaneAndTitlelessTodoAndDefaultsPriority() {
        List<Map<String, Object>> lanes = new ArrayList<>();
        Map<String, Object> nameless = new LinkedHashMap<>();
        nameless.put("todos", List.of(Map.of("title", "没有阶段名")));
        lanes.add(nameless);
        lanes.add(lane("待办", false, "", "ok"));

        Map<String, Object> result = BoardImport.importBoard(ctx, PROJECT, TYPE, lanes, false);
        assertEquals(1, result.get("lanes"), "无名字段应跳过");
        assertEquals(1, result.get("todos"), "空标题应跳过");
        Map<String, Object> row = db.one(
                "select priority from pm_todo where project_id = ? and work_type = ?", Arrays.asList(PROJECT, TYPE));
        assertEquals("MEDIUM", row.get("priority"), "优先级缺省应为 MEDIUM");
    }

    @Test
    void emptyLanesImportIsNoop() {
        Map<String, Object> result = BoardImport.importBoard(ctx, PROJECT, TYPE, List.of(), false);
        assertEquals(0, result.get("lanes"));
        assertEquals(0, result.get("todos"));
        assertEquals(0, lanes().size());
    }

    /**
     * S-53：**批量导入**跨多个插入块也必须全进、且顺序不乱。
     *
     * <p>2000 张卡远超每块 50 行（跨 40 块）——原来逐条 insert 会被请求超时撑爆，改成
     * 「一个事务 + 分块多行插入」后，这里既验数量、也验 `sort_rank` 仍按导入顺序递增。</p>
     */
    @Test
    void bulkImportInsertsAllAcrossChunks() {
        int total = 2000;
        String[] titles = new String[total];
        for (int i = 0; i < total; i++) {
            titles[i] = "卡" + i;
        }
        Map<String, Object> result = BoardImport.importBoard(ctx, PROJECT, TYPE,
                List.of(lane("批量", false, titles)), false);
        assertEquals(1, result.get("lanes"));
        assertEquals(total, result.get("todos"));
        assertEquals(total, todos(), "跨块后每张卡都要落库");

        List<Map<String, Object>> rows = db.list(
                "select sort_rank as r from pm_todo where project_id = ? and work_type = ? order by sort_rank",
                Arrays.asList(PROJECT, TYPE));
        assertEquals(total, rows.size());
        for (int i = 0; i < rows.size(); i++) {
            assertEquals((i + 1) * 1024.0, ((Number) rows.get(i).get("r")).doubleValue(), 0.001,
                    "第 " + i + " 张卡的 rank 应按导入顺序递增");
        }
    }

    // ── 处理器层（handle）：模式归一化、空 lanes 拒绝、回显 ────────────────

    @Test
    void handlerRejectsEmptyLanes() {
        assertEquals(1001, code(handle(Map.of("lanes", List.of()))), "没有可导入的阶段 → 1001");
        assertEquals(1001, code(handle(new LinkedHashMap<>())), "缺 lanes → 1001");
        assertEquals(1001, code(handle(Map.of("lanes", "不是数组"))), "lanes 非数组 → 1001");
    }

    @Test
    void handlerDefaultsToMergeAndEchoesMode() {
        Map<String, Object> out = data(handle(Map.of("lanes", List.of(lane("待办", true, "A")))));

        assertEquals("MERGE", out.get("mode"), "mode 缺省 MERGE");
        assertEquals(1, out.get("lanes"));
        assertEquals(1, out.get("todos"));
        assertFalse(BoardSupport.toBool(lanes().get(0).get("isDone")), "MERGE 忽略导入的 isDone");
    }

    @Test
    void handlerNormalizesLowerCaseReplaceMode() {
        Map<String, Object> out = data(handle(
                Map.of("mode", " replace ", "lanes", List.of(lane("Done", true, "Y")))));

        assertEquals("REPLACE", out.get("mode"), "mode 去空白 + 大写归一化");
        assertTrue(BoardSupport.toBool(lanes().get(0).get("isDone")), "REPLACE 让 isDone 生效");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object handle(Map<String, Object> body) {
        ScriptContext handled = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        handled.project = project;
        handled.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.body = new LinkedHashMap<>(body);
        handled.request = request;
        return new BoardImport().handle(handled);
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
