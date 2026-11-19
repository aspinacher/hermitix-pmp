package com.bb_docs.hermitix.orbit.mock;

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

/**
 * 挡板**列表**的分页与筛选（S-225）——从 {@link MockInstanceTests} 拆出（按主题拆类，S-210）。
 *
 * <p><b>为什么拆</b>：实例 CRUD 与列表查询是**两件事**（CRUD 测「台账写得对不对」，
 * 列表测「查得对不对、查得快不快」），放一起会让两个文件都超行数上限（500 行门禁）。</p>
 *
 * <p><b>钉五件事</b>：① 列表**带规则数**（「哪些挡板还空着」要一眼可见）；
 * ② 关键词筛选（名称 / 归属系统 / 描述三路）；③ 按归属系统 / 状态筛；
 * ④ **分页**（总数与列表一致、页大小真的生效）；⑤ 端口**等值**筛选，
 * 非数字端口**被忽略**（不塞进整数列比较）。</p>
 *
 * @author aspinacher
 * @since 2026-11-09
 */
class MockInstanceListTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("mock.instance.list")) {
            SqlCatalog.loadText("mock", Files.readString(
                    Path.of("app/plugins/mock/sql/mock.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("mock-instance-list-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("mock.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/mock/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshScope() {
        db.execute("delete from mock_rule");
        db.execute("delete from mock_instance");
    }

    /** 造一个实例（端口可指定）。 */
    private static long instance(String name, int port) {
        return db.insert("insert into mock_instance (name, system_code, project_id, node_id, http_port, "
                        + "work_dir, deploy_artifact_id, external, status, description, create_time, "
                        + "update_time, is_deleted) values (?, null, null, null, ?, null, null, 0, "
                        + "'UNKNOWN', null, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                java.util.Arrays.asList(name, port));
    }

    /** 造一个带归属系统与状态的实例。 */
    private static long instance(String name, String systemCode, String status) {
        return db.insert("insert into mock_instance (name, system_code, project_id, node_id, http_port, "
                        + "work_dir, deploy_artifact_id, external, status, description, create_time, "
                        + "update_time, is_deleted) values (?, ?, null, null, 11000, null, null, 0, "
                        + "?, null, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                java.util.Arrays.asList(name, systemCode, status));
    }

    /** 造一条交易（规则）。 */
    private static void rule(long instanceId, String name) {
        db.insert("insert into mock_rule (instance_id, name, method, path, resp_status, resp_headers, "
                        + "resp_body, delay_ms, enabled, order_index, create_time, update_time, is_deleted) "
                        + "values (?, ?, 'GET', '/x', 200, null, '{}', 0, 1, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                java.util.Arrays.asList(instanceId, name));
    }

    /** 带**查询参数**的上下文（筛选用）。 */
    private ScriptContext listContext(Map<String, String> params) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.params.putAll(params);
        ctx.request = request;
        return ctx;
    }

    /** 列表的行数组（信封 data 是 {@code {list,total}}）。 */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object envelope) {
        Map<String, Object> data = (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
        return (List<Map<String, Object>>) data.get("list");
    }

    /** 列表的**总数**。 */
    @SuppressWarnings("unchecked")
    private static int total(Object envelope) {
        Map<String, Object> data = (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
        return ((Number) data.get("total")).intValue();
    }

    private static Map<String, Object> rowNamed(List<Map<String, Object>> rows, String name) {
        return rows.stream().filter(r -> name.equals(r.get("name"))).findFirst().orElseThrow();
    }

    // ---------- 用例 ----------

    /**
     * **列表带规则数**——「哪些挡板还空着」要一眼可见（决策记录 §1.3）。
     *
     * <p>规则数用**聚合子查询**取（不是 join + group by）⇒
     * **没有规则的实例也带得出来**（计数为 0），且不改变主查询行数。</p>
     */
    @Test
    void listCarriesRuleCount() {
        long a = instance("有规则的挡板", 11000);
        long b = instance("空挡板", 11001);
        rule(a, "交易1");
        rule(a, "交易2");

        List<Map<String, Object>> rows = rows(new MockInstanceHandler().handle(listContext(Map.of())));
        assertEquals(2, rows.size());
        assertEquals(2, ((Number) rowNamed(rows, "有规则的挡板").get("ruleCount")).intValue(),
                "两个交易 ⇒ 规则数 2");
        assertEquals(0, ((Number) rowNamed(rows, "空挡板").get("ruleCount")).intValue(),
                "没有交易的挡板**也要出现**（计数 0）");
    }

    /** **关键词筛选**：名称 / 归属系统 / 描述 三路匹配。 */
    @Test
    void listFiltersByKeyword() {
        db.execute("insert into mock_instance (name, system_code, project_id, node_id, http_port, "
                        + "work_dir, deploy_artifact_id, external, status, description, create_time, "
                        + "update_time, is_deleted) values (?, 'pay', null, null, 11000, null, null, 0, "
                        + "'RUNNING', '交易系统的替身', '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                java.util.Arrays.asList("征信挡板"));
        instance("风控挡板", 11001);

        assertEquals(1, rows(new MockInstanceHandler().handle(listContext(Map.of("keyword", "征信")))).size(),
                "按名称筛");
        assertEquals(1, rows(new MockInstanceHandler().handle(listContext(Map.of("keyword", "pay")))).size(),
                "按归属系统 code 筛");
        assertEquals(1, rows(new MockInstanceHandler().handle(listContext(Map.of("keyword", "替身")))).size(),
                "按描述筛");
        assertEquals(0, rows(new MockInstanceHandler().handle(listContext(Map.of("keyword", "不存在的")))).size(),
                "筛不到时返回空");
    }

    /** **按归属系统 / 状态筛**。 */
    @Test
    void listFiltersBySystemAndStatus() {
        instance("A挡板", "pay", "RUNNING");
        instance("B挡板", "risk", "STOPPED");

        assertEquals(1, rows(new MockInstanceHandler().handle(listContext(Map.of("systemCode", "pay")))).size(),
                "按归属系统筛");
        assertEquals(1, rows(new MockInstanceHandler().handle(listContext(Map.of("status", "RUNNING")))).size(),
                "按状态筛");
        assertEquals(1, rows(new MockInstanceHandler().handle(listContext(Map.of("status", "running")))).size(),
                "状态**大小写不敏感**（前端可能传小写）");
        assertEquals(0, rows(new MockInstanceHandler().handle(listContext(Map.of("status", "不存在")))).size(),
                "状态不匹配时为空");
    }

    /** **分页**：总数与列表一致，且页大小真的生效。 */
    @Test
    void listIsPagedWithConsistentTotal() {
        for (int i = 0; i < 5; i++) {
            instance("挡板" + i, 11000 + i);
        }
        Object first = new MockInstanceHandler().handle(listContext(Map.of("pageSize", "2", "pageNum", "1")));
        assertEquals(2, rows(first).size(), "第一页只回 2 条");
        assertEquals(5, total(first), "总数是 5（与筛选条件一致）");

        Object second = new MockInstanceHandler().handle(listContext(Map.of("pageSize", "2", "pageNum", "2")));
        assertEquals(2, rows(second).size(), "第二页也是 2 条");
        assertEquals(5, total(second), "每页的总数都一样");

        Object last = new MockInstanceHandler().handle(listContext(Map.of("pageSize", "2", "pageNum", "3")));
        assertEquals(1, rows(last).size(), "最后一页只剩 1 条");
    }

    /** **端口筛选**：等值匹配；非数字端口**被忽略**（不塞进整数列比较）。 */
    @Test
    void listFiltersByPortAndIgnoresNonNumericPort() {
        instance("端口11000", 11000);
        instance("端口12000", 12000);

        assertEquals(1, rows(new MockInstanceHandler().handle(listContext(Map.of("port", "11000")))).size(),
                "按端口等值筛");
        assertEquals(1, rows(new MockInstanceHandler().handle(listContext(Map.of("port", "12000")))).size(),
                "另一个端口也只命中一条");
        assertEquals(2, rows(new MockInstanceHandler().handle(listContext(Map.of("port", "abc")))).size(),
                "非数字端口 ⇒ 忽略该条件（不报错、也不当筛选用）");
    }
}
