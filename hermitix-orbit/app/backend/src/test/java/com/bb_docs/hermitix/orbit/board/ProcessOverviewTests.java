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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **项目流程概览**（S-114 P1）——工作台「项目流程」卡的数据来源（阶段横条）。
 *
 * <p>钉三件事：① 首次打开种默认模板、且**已有阶段就不再种**（与「项目阶段」页同一份实现，
 * 空项目第一次进首页也能看到能读懂的阶段条）；② **按项目隔离**——阶段是项目级数据，
 * 别的项目的阶段不得串进来；③ 清单里那条**项目级路由真的在册**（path / handler / 权限码
 * 任一处写错，首页的卡片就会静默消失，只有对着真清单核才发现）。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ProcessOverviewTests {

    private static final long PROJECT_A = 1L;
    private static final long PROJECT_B = 2L;
    private static final Path MANIFEST = Path.of("app/plugins/project-board/plugin.json");

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.phase.listByProject")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("process-overview-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("po.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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

    @Test
    void seedsDefaultTemplateOnFirstOpen() {
        List<Map<String, Object>> phases = phasesOf(PROJECT_A);

        assertEquals(List.of("启动", "规划", "执行", "收尾"), names(phases));
        for (Map<String, Object> phase : phases) {
            assertEquals("PENDING", phase.get("status"), "默认模板都该是未开始：" + phase);
        }
    }

    @Test
    void customisedPhasesAreNotOverwrittenByDefaults() {
        // 项目自己建过一个阶段 → 不再补默认模板
        insertPhase(PROJECT_A, "需求分析", "ACTIVE", 0);

        List<Map<String, Object>> phases = phasesOf(PROJECT_A);

        assertEquals(List.of("需求分析"), names(phases));
        assertEquals("ACTIVE", phases.get(0).get("status"));
    }

    @Test
    void phasesAreScopedToTheirOwnProject() {
        insertPhase(PROJECT_A, "A 启动", "DONE", 0);
        insertPhase(PROJECT_B, "B 启动", "PENDING", 0);

        assertEquals(List.of("A 启动"), names(phasesOf(PROJECT_A)));
        assertEquals(List.of("B 启动"), names(phasesOf(PROJECT_B)));
    }

    @Test
    void orderedByOrderIndexNotById() {
        // 故意乱序插入：返回必须按 order_index
        insertPhase(PROJECT_A, "第三", "PENDING", 20);
        insertPhase(PROJECT_A, "第一", "PENDING", 0);
        insertPhase(PROJECT_A, "第二", "PENDING", 10);

        assertEquals(List.of("第一", "第二", "第三"), names(phasesOf(PROJECT_A)));
    }

    @Test
    void manifestDeclaresProjectLevelRoute() throws Exception {
        PluginManifest manifest = new ObjectMapper().readValue(MANIFEST.toFile(), PluginManifest.class);

        Map<String, Object> route = manifest.api.stream()
                .filter(item -> "/api/v1/projects/{projectSlug}/process-overview".equals(item.get("path")))
                .findFirst()
                .orElse(null);

        assertNotNull(route, "清单里没有项目级 process-overview 路由：首页「项目流程」卡会静默消失");
        assertEquals("GET", route.get("method"));
        assertEquals("com.bb_docs.hermitix.orbit.board.ProcessOverview", route.get("handler"));
        // 读需 board:view——与阶段列表一致；写成别的码会让不该看的人看到 / 该看的人看不到
        assertEquals("board:view", route.get("permission"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void insertPhase(long projectId, String name, String status, int orderIndex) {
        db.execute("insert into pm_phase (project_id, name, order_index, status, is_deleted, create_time, update_time)"
                + " values (?, ?, ?, ?, 0, '2026-11-06 10:00:00', '2026-11-06 10:00:00')",
                List.of(projectId, name, orderIndex, status));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> phasesOf(long projectId) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", projectId);
        project.put("name", "项目" + projectId);
        context.project = project;
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.body = new LinkedHashMap<>();
        context.request = request;

        Map<String, Object> envelope =
                (Map<String, Object>) new ProcessOverview().handle(context);
        return (List<Map<String, Object>>) ((Map<String, Object>) envelope.get("data")).get("phases");
    }

    private static List<String> names(List<Map<String, Object>> phases) {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> phase : phases) {
            names.add(String.valueOf(phase.get("name")));
        }
        return names;
    }
}
