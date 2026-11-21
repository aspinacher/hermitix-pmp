package com.bb_docs.hermitix.orbit.testcase;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用例 CRUD 家族（{@link CaseCreate} / {@link CaseUpdate} / {@link CaseDelete} / {@link CaseList} /
 * {@link CaseDetail}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉四件事：**一律按工作空间（project_id + work_type）隔离**——详情 / 更新 / 删除碰到别的空间即 1004；
 * 名必填（1001）、类型缺省 `API_TEST`；更新是**整体替换**且**版本号自增**；删除是**软删**（重复删即 1004）。
 * 列表分页、按关键词过滤、tags 转数组。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class CaseHandlersTests {

    private static final long PROJECT = 1L;
    private static final String WORK_TYPE = "functional";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("testcase.caseCreate.insert")) {
            SqlCatalog.loadText("testcase", Files.readString(
                    Path.of("app/plugins/delivery/sql/testcase/testcase.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("case-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("case.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/delivery/db/migration/V204__testcase_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from test_case");
    }

    // ── 新建 ────────────────────────────────────────────────────────────

    @Test
    void createRequiresNameAndDefaultsType() {
        assertEquals(1001, code(create(Map.of("description", "无题"))), "缺名");
        assertEquals(1001, code(create(Map.of("name", "   "))), "空白名");

        Map<String, Object> out = data(create(Map.of("name", "登录用例", "tags", List.of("smoke", "login"))));
        long id = ((Number) out.get("id")).longValue();
        assertEquals(1, ((Number) out.get("version")).intValue(), "新建版本号 1");

        Map<String, Object> row = db.one("select name, tags, case_type as \"caseType\", creator from test_case where id = ?",
                List.of(id));
        assertEquals("登录用例", row.get("name"));
        assertEquals("smoke,login", row.get("tags"), "标签列表拼成逗号串");
        assertEquals("API_TEST", row.get("caseType"), "类型缺省 API_TEST");
        assertEquals("alice", row.get("creator"), "创建人取当前用户");
    }

    // ── 详情 / 隔离 ──────────────────────────────────────────────────────

    @Test
    void detailIsScopedAndTagsBecomeArray() {
        long mine = createOk(Map.of("name", "甲", "tags", List.of("a", "b")));
        Map<String, Object> row = data(call(new CaseDetail(), mine, null, null));
        assertEquals("甲", row.get("name"));
        assertEquals(List.of("a", "b"), row.get("tags"), "详情给数组");

        assertEquals(1004, code(call(new CaseDetail(), 999999L, null, null)), "不存在");
        assertEquals(1004, code(callIn(new CaseDetail(), 2L, WORK_TYPE, mine, null, null)), "别的项目");
        assertEquals(1004, code(callIn(new CaseDetail(), PROJECT, "other", mine, null, null)), "别的工种");
    }

    // ── 更新（整体替换 + 版本自增）────────────────────────────────────────

    @Test
    void updateIsWholeReplaceAndBumpsVersion() {
        long id = createOk(Map.of("name", "旧名", "description", "旧描述", "module", "M1",
                "tags", List.of("x"), "caseType", "UI_TEST"));

        assertEquals(1004, code(call(new CaseUpdate(), 999999L, Map.of("name", "甲"), null)), "改不存在的");
        assertEquals(1001, code(call(new CaseUpdate(), id, Map.of("name", "  "), null)), "空名");

        Map<String, Object> out = data(call(new CaseUpdate(), id, Map.of("name", "新名", "caseType", "API_TEST"), null));
        assertEquals(2, ((Number) out.get("version")).intValue(), "版本自增");
        Map<String, Object> row = db.one("select description, tags, case_type as \"caseType\" from test_case where id = ?",
                List.of(id));
        assertNull(row.get("description"), "整体替换：没提交的字段被清空");
        assertNull(row.get("tags"));
        assertEquals("API_TEST", row.get("caseType"));
    }

    // ── 删除（软删）──────────────────────────────────────────────────────

    @Test
    void deleteIsSoftAndScoped() {
        long id = createOk(Map.of("name", "待删"));
        assertEquals(true, data(call(new CaseDelete(), id, null, null)).get("deleted"));
        assertEquals(1, ((Number) db.one("select is_deleted as d from test_case where id = ?", List.of(id))
                .get("d")).intValue(), "软删而非物理删");
        assertEquals(1004, code(call(new CaseDelete(), id, null, null)), "重复删即 1004");
        assertEquals(1004, code(callIn(new CaseDelete(), 2L, WORK_TYPE, id, null, null)), "别的项目删不动");
    }

    // ── 列表 ────────────────────────────────────────────────────────────

    @Test
    void listIsScopedAndFiltersByKeyword() {
        createOk(Map.of("name", "登录用例", "description", "涵盖短信"));
        createOk(Map.of("name", "下单用例"));
        createIn(2L, WORK_TYPE, Map.of("name", "别人项目的用例"));

        Map<String, Object> all = page(call(new CaseList(), null, null, null));
        assertEquals(2, ((Number) all.get("total")).intValue(), "只本工作空间");

        Map<String, Object> hit = page(call(new CaseList(), null, null, Map.of("keyword", "短信")));
        assertEquals(1, ((Number) hit.get("total")).intValue(), "按描述命中");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) hit.get("list");
        assertEquals("登录用例", rows.get(0).get("name"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long createOk(Map<String, Object> body) {
        return ((Number) data(create(body)).get("id")).longValue();
    }

    private static Object create(Map<String, Object> body) {
        return call(new CaseCreate(), null, body, null);
    }

    private static Object createIn(long projectId, String workType, Map<String, Object> body) {
        return callIn(new CaseCreate(), projectId, workType, null, null, body);
    }

    private static Object call(ApiHandler handler, Long id, Map<String, Object> body, Map<String, String> params) {
        return callIn(handler, PROJECT, WORK_TYPE, id, params, body);
    }

    private static Object callIn(ApiHandler handler, long projectId, String workType, Long id,
                                 Map<String, String> params, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", projectId);
        ctx.project = project;
        ctx.workType = workType;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        if (id != null) {
            request.pathVars.put("id", String.valueOf(id));
        }
        request.body = new LinkedHashMap<>();
        if (body != null) {
            request.body.putAll(body);
        }
        if (params != null) {
            request.params.putAll(params);
        }
        ctx.request = request;
        return handler.handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> page(Object raw) {
        return (Map<String, Object>) env(raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = env(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) env(raw).get("data");
    }
}
