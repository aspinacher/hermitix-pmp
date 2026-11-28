package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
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
 * 缺陷查询家族（{@link DefectList} / {@link DefectProjectList} / {@link DefectDetail} /
 * {@link DefectProjectDetail}）：真 SQLite（内核 `sys_system` / `sys_project` + 插件 `defect` /
 * `defect_link`）+ 真 SQL 目录，直调 handler。
 *
 * <p>钉四件事：**工作类型**是列表与详情的默认边界（带 `:project` 的路由 `allTypes=true` 才跨类型）；
 * 响应里**显式带出所属项目 / 系统**；非管理员的**行级过滤**——只看 `assignee_id` 是自己的；
 * 详情带出关联对象 `links`，跨作用域 / 不存在一律 1004。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DefectQueryTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.list.where")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-query-test");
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
        db.execute("delete from m11_defect_link");
        db.execute("delete from sys_project");
        db.execute("delete from sys_system");
        db.execute("insert into sys_system (id, name, code) values (1, '系统甲', 'sys-a')");
        db.execute("insert into sys_project (id, system_id, name, slug, visibility) values"
                + " (1, 1, '项目甲', 'proj-a', 'PUBLIC')");
    }

    // ── 列表：工作类型边界 + 归属信息 ─────────────────────────────────────

    @Test
    void listIsScopedByWorkTypeAndCarriesProjectInfo() {
        defect(PROJECT, TYPE, "甲", null);
        defect(PROJECT, "api", "乙", null);
        defect(PROJECT, TYPE, "丙", null);

        List<Map<String, Object>> mine = list(new DefectList(), TYPE, Map.of(), null);
        assertEquals(2, mine.size(), "只看当前工作类型");
        assertEquals("丙", mine.get(0).get("title"), "按 id 倒序，后建的在前");
        assertEquals(TYPE, mine.get(0).get("workType"));
        assertEquals("项目甲", mine.get(0).get("projectName"), "带出所属项目");
        assertEquals("系统甲", mine.get(0).get("systemName"), "带出所属系统");

        List<Map<String, Object>> all = list(new DefectProjectList(), TYPE, Map.of(), null);
        assertEquals(3, all.size(), "项目范围跨工作类型");
        assertTrue(all.stream().anyMatch(r -> "api".equals(r.get("workType"))));
    }

    // ── 行级过滤：非管理员只看自己名下 ────────────────────────────────────

    @Test
    void nonAdminSeesOnlyOwnAssignedDefects() {
        defect(PROJECT, TYPE, "给我", Map.of("assigneeId", 7));
        defect(PROJECT, TYPE, "给别人", Map.of("assigneeId", 8));
        defect(PROJECT, TYPE, "没人管", null);

        Map<String, Object> alice = user(7L, "alice", null);
        List<Map<String, Object>> own = list(new DefectList(), TYPE, Map.of(), alice);
        assertEquals(1, own.size(), "非管理员只看 assignee_id = 自己");
        assertEquals("给我", own.get(0).get("title"));

        Map<String, Object> admin = user(7L, "alice", List.of("ADMIN"));
        assertEquals(3, list(new DefectList(), TYPE, Map.of(), admin).size(), "管理员全量");
    }

    // ── 列表：筛选条件 ──────────────────────────────────────────────────

    @Test
    void listAppliesEachFilter() {
        defect(PROJECT, TYPE, "登录失败", Map.of("status", "FIXING", "severity", "严重", "module", "登录",
                "assignee", "张三", "category", "功能", "assigneeId", 7, "source", "回归",
                "description", "密码错误"));
        defect(PROJECT, TYPE, "下单超时", Map.of("status", "NEW", "severity", "一般", "module", "订单",
                "assignee", "李四", "category", "性能", "assigneeId", 8, "source", "手工"));

        assertEquals(1, list(new DefectList(), TYPE, Map.of("keyword", "登录"), null).size(), "标题命中");
        assertEquals(1, list(new DefectList(), TYPE, Map.of("keyword", "密码"), null).size(), "描述命中");
        assertEquals(1, list(new DefectList(), TYPE, Map.of("status", "FIXING"), null).size());
        assertEquals(1, list(new DefectList(), TYPE, Map.of("severity", "一般"), null).size());
        assertEquals(1, list(new DefectList(), TYPE, Map.of("module", "登录"), null).size());
        assertEquals(1, list(new DefectList(), TYPE, Map.of("assignee", "张三"), null).size());
        assertEquals(1, list(new DefectList(), TYPE, Map.of("category", "性能"), null).size());
        assertEquals(1, list(new DefectList(), TYPE, Map.of("assigneeId", "8"), null).size());
        assertEquals(1, list(new DefectList(), TYPE, Map.of("source", "回归"), null).size());
    }

    @Test
    void listFiltersByLinkedRef() {
        long linked = defect(PROJECT, TYPE, "关联用例", null);
        defect(PROJECT, TYPE, "无关", null);
        db.execute("insert into m11_defect_link (defect_id, ref_type, ref_id) values (?, 'CASE', 5)",
                Arrays.asList(linked));

        List<Map<String, Object>> rows = list(new DefectList(), TYPE,
                Map.of("refType", "CASE", "refId", "5"), null);
        assertEquals(1, rows.size());
        assertEquals("关联用例", rows.get(0).get("title"));
    }

    @Test
    void listPagesAndReportsTotal() {
        defect(PROJECT, TYPE, "一", null);
        defect(PROJECT, TYPE, "二", null);
        defect(PROJECT, TYPE, "三", null);

        Map<String, Object> data = data(new DefectList().handle(ctx(TYPE, null, Map.of("pageSize", "2"), null)));
        assertEquals(3, ((Number) data.get("total")).intValue(), "总数不受分页影响");
        assertEquals(2, rows(data).size(), "本页取 2 条");
    }

    // ── 详情：工作类型边界 + 关联对象 ────────────────────────────────────

    @Test
    void detailScopedByWorkTypeAndCarriesLinks() {
        long mine = defect(PROJECT, TYPE, "本类型", null);
        db.execute("insert into m11_defect_link (defect_id, ref_type, ref_id) values (?, 'PERF_EXECUTION', 9)",
                Arrays.asList(mine));
        long other = defect(PROJECT, "api", "别类型", null);

        Map<String, Object> out = data(new DefectDetail().handle(ctx(TYPE, mine, Map.of(), null)));
        assertEquals("本类型", out.get("title"));
        assertEquals(TYPE, out.get("workType"));
        assertEquals("项目甲", out.get("projectName"));
        assertEquals(1, ((List<?>) out.get("links")).size(), "带出关联对象");
        assertEquals("PERF_EXECUTION", ((Map<?, ?>) ((List<?>) out.get("links")).get(0)).get("refType"));

        assertEquals(1004, code(new DefectDetail().handle(ctx(TYPE, other, Map.of(), null))),
                "别的工作类型：详情取不到");
        Map<String, Object> cross = data(new DefectProjectDetail().handle(ctx(TYPE, other, Map.of(), null)));
        assertEquals("别类型", cross.get("title"), "项目范围详情跨工作类型");
        assertEquals("api", cross.get("workType"));

        assertEquals(1004, code(new DefectDetail().handle(ctx(TYPE, 999999L, Map.of(), null))), "不存在");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long defect(long projectId, String workType, String title, Map<String, Object> extras) {
        Map<String, Object> e = extras == null ? Map.of() : extras;
        return db.insert("insert into m11_defect (project_id, work_type, title, description, module, severity,"
                        + " priority, status, assignee, category, assignee_id, source, is_deleted, create_time,"
                        + " update_time) values (?, ?, ?, ?, ?, ?, 'MEDIUM', ?, ?, ?, ?, ?, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                Arrays.asList(projectId, workType, title, e.get("description"), e.get("module"),
                        e.get("severity"), e.getOrDefault("status", "NEW"), e.get("assignee"),
                        e.get("category"), e.get("assigneeId"), e.get("source")));
    }

    private static Map<String, Object> user(long userId, String username, List<String> roles) {
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("userId", userId);
        u.put("username", username);
        if (roles != null) {
            u.put("roles", roles);
        }
        return u;
    }

    private static List<Map<String, Object>> list(Object handler, String workType,
                                                  Map<String, Object> params, Map<String, Object> user) {
        return rows(data(run(handler, workType, params, user)));
    }

    private static Object run(Object handler, String workType, Map<String, Object> params,
                              Map<String, Object> user) {
        return ((ApiHandler) handler).handle(ctx(workType, null, params, user));
    }

    private static ScriptContext ctx(String workType, Long defectId, Map<String, Object> params,
                                     Map<String, Object> user) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = workType;
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        Map<String, String> pathVars = new LinkedHashMap<>();
        if (defectId != null) {
            pathVars.put("id", String.valueOf(defectId));
        }
        request.pathVars = pathVars;
        request.params = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : params.entrySet()) {
            request.params.put(e.getKey(), String.valueOf(e.getValue()));
        }
        request.body = new LinkedHashMap<>();
        ctx.request = request;
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("list");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
