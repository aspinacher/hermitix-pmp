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
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * **项目级**看板导入导出（{@link ProjectBoardExport} / {@link ProjectBoardImport}）的语义：
 * 导出按工作类型聚合全部有数据的看板；导入按 body 里每个条目的 `workType` 落库、并**用已知工作类型白名单过滤**。
 *
 * <p>用**真 SQLite + 真处理器 + 真 SQL 目录**跑（与 {@code BoardImportTests} 同法）。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
class ProjectBoardIoTests {

    private static final long PROJECT = 1L;
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.lane.exportList")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("project-board-io-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("io.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
    }

    private static ScriptContext context(Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        project.put("name", "支付服务");
        ctx.project = project;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    private static Map<String, Object> lane(String name, String... titles) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (String title : titles) {
            items.add(new LinkedHashMap<>(Map.of("title", title)));
        }
        Map<String, Object> lane = new LinkedHashMap<>();
        lane.put("name", name);
        lane.put("todos", items);
        return lane;
    }

    private static Map<String, Object> board(String workType, String laneName, String title) {
        Map<String, Object> board = new LinkedHashMap<>();
        board.put("workType", workType);
        board.put("lanes", List.of(lane(laneName, title)));
        return board;
    }

    private static long todosIn(String type) {
        return ((Number) db.one(
                "select count(*) as c from pm_todo where project_id = ? and work_type = ? and is_deleted = 0",
                Arrays.asList(PROJECT, type)).get("c")).longValue();
    }

    @Test
    void exportAggregatesAllWorkTypesWithData() {
        BoardImport.importBoard(context(null), PROJECT, "functional", List.of(lane("待办", "F1")), false);
        BoardImport.importBoard(context(null), PROJECT, "performance", List.of(lane("待办", "P1")), false);

        Map<String, Object> data = data(new ProjectBoardExport().handle(context(null)));
        assertEquals("hermitix-orbit.project-board", data.get("format"));
        assertEquals("支付服务", data.get("projectName"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> boards = (List<Map<String, Object>>) data.get("boards");
        Set<String> types = boards.stream().map((b) -> (String) b.get("workType")).collect(Collectors.toSet());
        assertEquals(Set.of("functional", "performance"), types);
    }

    @Test
    void importRoutesByBodyWorkTypeAndSkipsUnknown() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mode", "MERGE");
        body.put("boards", List.of(
                board("performance", "P-待办", "P1"),
                board("bogus", "X-待办", "X1")));

        Map<String, Object> data = data(new ProjectBoardImport().handle(context(body)));
        assertEquals(1, data.get("boards"), "未知识别类型应被跳过");
        assertEquals(1, data.get("lanes"));
        assertEquals(1, data.get("todos"));
        assertEquals(1, todosIn("performance"));
        assertEquals(0, todosIn("bogus"), "未知工作类型不应落库");
    }

    @Test
    void importWithNoBoardsIsRejected() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("boards", List.of());
        Object envelope = new ProjectBoardImport().handle(context(body));
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) envelope;
        assertEquals(1001, result.get("code"));
    }
}
