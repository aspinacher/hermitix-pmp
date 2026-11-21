package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.plugin.PluginManifest;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **阶段排序**（S-118「管理阶段」的上移 / 下移）——`PUT .../lanes` 集合级重排。
 *
 * <p>钉的是**严格集合校验**：提交的 id 必须正好是这套阶段的全部、不多不少——少一个会留下两个
 * 同序的阶段（排序结果不确定）、多一个就是动了别的项目 / 工作类型的阶段。任一种都**一条都不许改**。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class LaneOrderTests {

    private static final long PROJECT_A = 1L;
    private static final long PROJECT_B = 2L;
    private static final String FUNCTIONAL = "functional";
    private static final String PERFORMANCE = "performance";
    private static final Path MANIFEST = Path.of("app/modules/project-board/module.json");

    private static Database database;
    private static DataAccess db;
    private static long laneA1;
    private static long laneA2;
    private static long laneA3;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.lane.list")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/modules/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("lane-order-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("lo.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/project-board/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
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
        // 默认一套：待处理 / 处理中 / 已完成（bool 位 4 列由 buildHelper 的 insert 提供）
        laneA1 = insertLane(PROJECT_A, FUNCTIONAL, "待处理", 0, 0);
        laneA2 = insertLane(PROJECT_A, FUNCTIONAL, "处理中", 0, 1);
        laneA3 = insertLane(PROJECT_A, FUNCTIONAL, "已完成", 1, 2);
    }

    @Test
    void reordersToSubmittedSequence() {
        Map<String, Object> result = order(PROJECT_A, FUNCTIONAL, List.of(laneA3, laneA1, laneA2));

        assertEquals(0, codeOf(result), "应当成功：" + result);
        assertEquals(List.of("已完成", "待处理", "处理中"), namesOf(PROJECT_A, FUNCTIONAL));
        // order_index 被重写为 0,1,2
        assertEquals(List.of(0, 1, 2), ordersOf(PROJECT_A, FUNCTIONAL));
    }

    @Test
    void rejectsPartialListAndChangesNothing() {
        Map<String, Object> result = order(PROJECT_A, FUNCTIONAL, List.of(laneA3, laneA1));

        assertEquals(1001, codeOf(result), "缺项必须拒绝：" + result);
        assertEquals(List.of("待处理", "处理中", "已完成"), namesOf(PROJECT_A, FUNCTIONAL), "拒绝时一条都不许改");
    }

    @Test
    void rejectsForeignLaneAndChangesNothing() {
        long foreign = insertLane(PROJECT_B, FUNCTIONAL, "别人的阶段", 0, 0);

        Map<String, Object> result = order(PROJECT_A, FUNCTIONAL, List.of(laneA1, laneA2, laneA3, foreign));

        assertEquals(1001, codeOf(result), "混入别的项目的阶段必须拒绝：" + result);
        assertEquals(List.of("待处理", "处理中", "已完成"), namesOf(PROJECT_A, FUNCTIONAL), "拒绝时一条都不许改");
    }

    @Test
    void rejectsDuplicates() {
        Map<String, Object> result = order(PROJECT_A, FUNCTIONAL, List.of(laneA1, laneA1, laneA3));

        assertEquals(1001, codeOf(result), "重复 id 必须拒绝：" + result);
        assertEquals(List.of("待处理", "处理中", "已完成"), namesOf(PROJECT_A, FUNCTIONAL));
    }

    @Test
    void otherWorkTypeLanesAreSeparate() {
        // 同一项目、另一工作类型：是另一套阶段，A-functional 的 id 不构成它的排列
        insertLane(PROJECT_A, PERFORMANCE, "性能待办", 0, 0);
        insertLane(PROJECT_A, PERFORMANCE, "性能完成", 1, 1);

        Map<String, Object> result = order(PROJECT_A, PERFORMANCE, List.of(laneA1, laneA3));

        assertEquals(1001, codeOf(result), "跨工作类型必须拒绝：" + result);
        assertEquals(List.of("性能待办", "性能完成"), namesOf(PROJECT_A, PERFORMANCE));
    }

    @Test
    void manifestDeclaresCollectionLevelReorderRoute() throws Exception {
        PluginManifest manifest = new ObjectMapper().readValue(MANIFEST.toFile(), PluginManifest.class);

        List<Map<String, Object>> putLanes = new ArrayList<>();
        for (Map<String, Object> route : manifest.api) {
            if ("PUT".equals(route.get("method"))
                    && "/api/v1/projects/{projectSlug}/{workType}/lanes".equals(route.get("path"))) {
                putLanes.add(route);
            }
        }

        assertEquals(1, putLanes.size(), "PUT .../lanes 应当恰好一条（是集合级重排）：" + putLanes);
        Map<String, Object> route = putLanes.get(0);
        assertEquals("com.bb_docs.hermitix.orbit.board.LaneOrder", route.get("handler"));
        assertEquals("project:configure", route.get("permission"));
        // 别撞上 PUT .../lanes/{laneId}（多一段）——写错就会把 "order" 当成 laneId 去 parse
        assertTrue(manifest.api.stream().anyMatch(item -> "PUT".equals(item.get("method"))
                        && "/api/v1/projects/{projectSlug}/{workType}/lanes/{laneId}".equals(item.get("path"))),
                "单条更新路由应在册（与集合级重排并存）");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Map<String, Object> order(long projectId, String workType, List<Long> ids) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", projectId);
        context.project = project;
        context.workType = workType;
        ServerRequest request = new ServerRequest();
        request.method = "PUT";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ids", ids);
        request.body = body;
        context.request = request;
        @SuppressWarnings("unchecked")
        Map<String, Object> envelope = (Map<String, Object>) new LaneOrder().handle(context);
        return envelope;
    }

    private static int codeOf(Map<String, Object> envelope) {
        Object code = envelope.get("code");
        return code instanceof Number number ? number.intValue() : -1;
    }

    private static long insertLane(long projectId, String workType, String name, int isDone, int orderIndex) {
        return db.insert("insert into pm_lane"
                        + " (project_id, work_type, name, is_done, order_index, color, create_time, update_time)"
                        + " values (?, ?, ?, ?, ?, '#1890ff', '2026-11-06 10:00:00', '2026-11-06 10:00:00')",
                Arrays.asList(projectId, workType, name, isDone, orderIndex));
    }

    private static List<Map<String, Object>> lanesOf(long projectId, String workType) {
        return db.list("select id, name, order_index as \"orderIndex\" from pm_lane"
                + " where project_id = ? and work_type = ? order by order_index, id",
                Arrays.asList(projectId, workType));
    }

    private static List<String> namesOf(long projectId, String workType) {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> lane : lanesOf(projectId, workType)) {
            names.add(String.valueOf(lane.get("name")));
        }
        return names;
    }

    private static List<Integer> ordersOf(long projectId, String workType) {
        List<Integer> orders = new ArrayList<>();
        for (Map<String, Object> lane : lanesOf(projectId, workType)) {
            orders.add(((Number) lane.get("orderIndex")).intValue());
        }
        return orders;
    }
}
