package com.bb_docs.hermitix.orbit.perf;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **监控拓扑**（S-198）：多级树的增 / 改 / 删 / 查。
 *
 * <p>钉住：① 任意深度、`parentId` 自引用成树；② 名必填（1001）；③ 父节点须真实存在（1004）；
 * ④ **不能成环**——挂到自己的后代下拒（1006）；⑤ 删除两道闸——有子节点 / 被场景绑定（1007）；
 * ⑥ 作用域按「项目 × 工作类型」隔离；⑦ **同父下名唯一**（S-173）——顶层（NULL 父）靠脚本查重、
 * 非顶层另有库层唯一键兜底。</p>
 */
class MonitorTopologyTests {

    private static final long PROJECT = 5L;
    private static final String TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.monitorTopology.list")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("monitor-topo-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("topo.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from perf_monitor_topology");
        db.execute("delete from perf_plan_group");
    }

    private static ScriptContext ctx(String method, Long id, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = id == null
                ? "/api/v1/projects/p/performance/monitor-topology"
                : "/api/v1/projects/p/performance/monitor-topology/" + id;
        Map<String, String> vars = new LinkedHashMap<>();
        if (id != null) {
            vars.put("id", String.valueOf(id));
        }
        request.pathVars = vars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return context;
    }

    private static long create(Long parentId, String kind, String name) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (parentId != null) {
            body.put("parentId", parentId);
        }
        body.put("kind", kind);
        body.put("name", name);
        Object envelope = new MonitorTopologyHandler().handle(ctx("POST", null, body));
        return ((Number) dataOf(envelope).get("id")).longValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    private static int codeOf(Object envelope) {
        Object code = ((Map<?, ?>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list() {
        Object envelope = new MonitorTopologyHandler().handle(ctx("GET", null, null));
        return (List<Map<String, Object>>) ((Map<String, Object>) envelope).get("data");
    }

    private static Map<Long, Map<String, Object>> byId(List<Map<String, Object>> rows) {
        Map<Long, Map<String, Object>> index = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            index.put(((Number) row.get("id")).longValue(), row);
        }
        return index;
    }

    private static Long parentOf(Map<String, Object> row) {
        Object parent = row.get("parentId");
        return parent == null ? null : ((Number) parent).longValue();
    }

    @Test
    void createArbitraryDepthTree() {
        long sys = create(null, "SYSTEM", "核心账务系统");
        long module = create(sys, "MODULE", "支付");
        long host = create(module, "HOST", "主机A");

        List<Map<String, Object>> rows = list();
        assertEquals(3, rows.size());
        Map<Long, Map<String, Object>> index = byId(rows);
        assertNull(parentOf(index.get(sys)), "顶层节点 parentId 为空");
        assertEquals(sys, parentOf(index.get(module)));
        assertEquals(module, parentOf(index.get(host)));
        assertEquals("HOST", index.get(host).get("kind"));
    }

    @Test
    void createRequiresName() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("kind", "SYSTEM");
        assertEquals(1001, codeOf(new MonitorTopologyHandler().handle(ctx("POST", null, body))));
    }

    @Test
    void unknownParentRejected() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("parentId", 999999);
        body.put("kind", "MODULE");
        body.put("name", "悬空");
        assertEquals(1004, codeOf(new MonitorTopologyHandler().handle(ctx("POST", null, body))));
    }

    @Test
    void updateRenamesAndReparents() {
        long a = create(null, "SYSTEM", "A");
        long b = create(null, "SYSTEM", "B");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("kind", "MODULE");
        body.put("name", "B-改");
        body.put("parentId", a);
        assertEquals(0, codeOf(new MonitorTopologyHandler().handle(ctx("PUT", b, body))));

        Map<Long, Map<String, Object>> index = byId(list());
        assertEquals("B-改", index.get(b).get("name"));
        assertEquals(a, parentOf(index.get(b)));
        assertEquals("MODULE", index.get(b).get("kind"));
    }

    /** 不能把节点挂到它**自己的后代**下——否则成环，树就废了。 */
    @Test
    void reparentUnderOwnDescendantRejected() {
        long sys = create(null, "SYSTEM", "S");
        long module = create(sys, "MODULE", "M");
        long host = create(module, "HOST", "H");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("kind", "SYSTEM");
        body.put("name", "S");
        body.put("parentId", host);
        assertEquals(1006, codeOf(new MonitorTopologyHandler().handle(ctx("PUT", sys, body))));
    }

    @Test
    void deleteBlockedWhileHasChildren() {
        long sys = create(null, "SYSTEM", "S");
        create(sys, "MODULE", "M");
        assertEquals(1007, codeOf(new MonitorTopologyHandler().handle(ctx("DELETE", sys, null))));
    }

    @Test
    void deleteBlockedWhileSceneBound() {
        long sys = create(null, "SYSTEM", "S");
        db.insert("insert into perf_plan_group (project_id, work_type, name, monitor_node_id, script_parallel, delay_sec)"
                + " values (?, ?, '场景X', ?, 0, 0)", List.of(PROJECT, TYPE, sys));
        assertEquals(1007, codeOf(new MonitorTopologyHandler().handle(ctx("DELETE", sys, null))),
                "被场景绑定则禁删");
    }

    @Test
    void deleteLeafSucceeds() {
        long sys = create(null, "SYSTEM", "S");
        assertEquals(0, codeOf(new MonitorTopologyHandler().handle(ctx("DELETE", sys, null))));
        assertTrue(list().isEmpty(), "删掉后树空");
    }

    @Test
    void deleteUnknownRejected() {
        assertEquals(1004, codeOf(new MonitorTopologyHandler().handle(ctx("DELETE", 999999L, null))));
    }

    @Test
    void isolatedPerWorkType() {
        create(null, "SYSTEM", "S");
        ScriptContext other = ctx("GET", null, null);
        other.workType = "chaos";
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> data =
                (List<Map<String, Object>>) ((Map<String, Object>) new MonitorTopologyHandler().handle(other)).get("data");
        assertTrue(data.isEmpty(), "别的工作类型下不应看到本工作类型的拓扑");
    }

    /** 改节点：走 PUT，返回信封码。 */
    private static int update(long id, Long parentId, String kind, String name) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (parentId != null) {
            body.put("parentId", parentId);
        }
        body.put("kind", kind);
        body.put("name", name);
        return codeOf(new MonitorTopologyHandler().handle(ctx("PUT", id, body)));
    }

    /** 同一父节点下**不能同名**（S-173）。 */
    @Test
    void duplicateNameUnderSameParentRejected() {
        long sys = create(null, "SYSTEM", "核心");
        assertEquals(0, codeOf(new MonitorTopologyHandler().handle(ctx("POST", null, body(sys, "MODULE", "支付")))));
        assertEquals(1005,
                codeOf(new MonitorTopologyHandler().handle(ctx("POST", null, body(sys, "HOST", "支付")))),
                "同父下重名应被拒（哪怕 kind 不同）");
    }

    /** 顶层节点（parentId 空）也按名查重——库层唯一索引约束不了 NULL，靠脚本查重兜住。 */
    @Test
    void duplicateNameAtRootRejected() {
        create(null, "SYSTEM", "核心");
        assertEquals(1005, codeOf(new MonitorTopologyHandler().handle(ctx("POST", null, body(null, "SYSTEM", "核心")))),
                "顶层重名应被拒");
    }

    /** 不同父节点下同名互不影响。 */
    @Test
    void sameNameUnderDifferentParentsAllowed() {
        long a = create(null, "SYSTEM", "A");
        long b = create(null, "SYSTEM", "B");
        assertEquals(0, codeOf(new MonitorTopologyHandler().handle(ctx("POST", null, body(a, "MODULE", "公共")))),
                "A 下叫「公共」");
        assertEquals(0, codeOf(new MonitorTopologyHandler().handle(ctx("POST", null, body(b, "MODULE", "公共")))),
                "B 下也叫「公共」应放行");
    }

    /** 改名撞兄弟 → 1005；改回自己的名字 → 放行（排除自己）。 */
    @Test
    void renameNameUniqueness() {
        long sys = create(null, "SYSTEM", "S");
        long m1 = create(sys, "MODULE", "甲");
        long m2 = create(sys, "MODULE", "乙");
        assertEquals(1005, update(m2, sys, "MODULE", "甲"), "改成兄弟的名字应被拒");
        assertEquals(0, update(m2, sys, "MODULE", "乙"), "改回自己原本的名字应放行");
    }

    /** 库层唯一键兜底：绕过插件的直插同父重名也要被拒。 */
    @Test
    void dbUniqueKeyRejectsBypassingDuplicate() {
        long sys = create(null, "SYSTEM", "S");
        create(sys, "MODULE", "甲");
        assertThrows(RuntimeException.class, () ->
                db.insert("insert into perf_monitor_topology (project_id, work_type, parent_id, name, kind)"
                                + " values (?, ?, ?, ?, ?)",
                        List.of(PROJECT, TYPE, sys, "甲", "MODULE")));
    }

    private static Map<String, Object> body(Long parentId, String kind, String name) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (parentId != null) {
            body.put("parentId", parentId);
        }
        body.put("kind", kind);
        body.put("name", name);
        return body;
    }
}
