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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 看板视图（{@link BoardView}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉四件事：**空工作空间首次打开即惰性建默认阶段**（最后一个是 Done）；阶段名可被基础配置顶替；
 * 卡片按 `laneId` 分到阶段桶、key 形如 `PAY-<id>`、tags 转数组；**默认只看未归档**，`?archived=1` 才带出归档的。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class BoardViewTests {

    private static final long PROJECT = 1L;
    private static final String WORK_TYPE = "task";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.lane.list")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("board-view-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("board.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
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
    void clean() {
        db.execute("delete from pm_todo");
        db.execute("delete from pm_lane");
        db.execute("delete from sys_config where config_key = 'board.default.lanes'");
    }

    @Test
    void seedsDefaultLanesWhenNone() {
        List<Map<String, Object>> lanes = lanes(call(null));
        assertEquals(4, lanes.size(), "内置四阶段");
        assertEquals("待处理", lanes.get(0).get("name"));
        assertEquals(false, lanes.get(0).get("isDone"));
        assertEquals(true, lanes.get(lanes.size() - 1).get("isDone"), "最后一个阶段是 Done");
        assertEquals(4, count("pm_lane"), "惰性建好后落库");
    }

    @Test
    void respectsConfiguredLaneNames() {
        db.insert("insert into sys_config (config_key, config_value) values ('board.default.lanes', '待办, 进行中, 完成')",
                List.of());
        List<Map<String, Object>> lanes = lanes(call(null));
        assertEquals(3, lanes.size(), "配置顶替内置");
        assertEquals("待办", lanes.get(0).get("name"));
        assertEquals("完成", lanes.get(2).get("name"));
        assertEquals(true, lanes.get(2).get("isDone"));
    }

    @Test
    void bucketsTodosWithKeyAndTags() {
        long lane1 = addLane("待处理", 0, 0);
        long lane2 = addLane("已完成", 1, 1);
        long t1 = addTodo(lane1, "卡片一", "a,b", 0);
        addTodo(lane2, "卡片二", null, 0);

        List<Map<String, Object>> lanes = lanes(call(null));
        assertEquals(2, lanes.size());
        List<Map<String, Object>> bucket1 = bucket(lanes.get(0));
        assertEquals(1, bucket1.size());
        assertEquals("PAY-" + t1, bucket1.get(0).get("key"), "key 用项目 slug 大写 + id");
        assertEquals(List.of("a", "b"), bucket1.get(0).get("tags"), "tags 转数组");
    }

    @Test
    void archivedHiddenByDefaultShownWhenAsked() {
        long lane = addLane("待处理", 0, 0);
        addTodo(lane, "活着的", null, 0);
        addTodo(lane, "归档的", null, 1);

        assertEquals(1, bucket(lanes(call(null)).get(0)).size(), "默认只看未归档");
        assertEquals(2, bucket(lanes(call(Map.of("archived", "1"))).get(0)).size(), "archived=1 连归档一起给");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static int count(String table) {
        return ((Number) db.one("select count(1) as c from " + table).get("c")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> lanes(Object raw) {
        return (List<Map<String, Object>>) ((Map<String, Object>) env(raw).get("data")).get("lanes");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> bucket(Map<String, Object> lane) {
        return (List<Map<String, Object>>) lane.get("todos");
    }

    private static long addLane(String name, int isDone, int order) {
        return db.insert("insert into pm_lane (project_id, work_type, name, is_done, order_index)"
                + " values (?, ?, ?, ?, ?)", Arrays.asList(PROJECT, WORK_TYPE, name, isDone, order));
    }

    private static long addTodo(long laneId, String title, String tags, int archived) {
        return db.insert("insert into pm_todo (project_id, work_type, lane_id, title, tags, archived)"
                + " values (?, ?, ?, ?, ?, ?)", Arrays.asList(PROJECT, WORK_TYPE, laneId, title, tags, archived));
    }

    private static Object call(Map<String, String> params) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        project.put("slug", "pay");
        ctx.project = project;
        ctx.workType = WORK_TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars = new LinkedHashMap<>();
        if (params != null) {
            request.params.putAll(params);
        }
        ctx.request = request;
        return new BoardView().handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }
}
