package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 缺陷**新建**（{@link DefectCreate}）与**状态流转**（{@link DefectTransition}）的语义：
 * 默认值（严重程度「一般」/ 优先级 MEDIUM / 初始 NEW）、报了人、空标题被拒；流转**必须落在状态机允许的目标**上，
 * 否则 1006；不存在 1004。
 *
 * <p>用**真 SQLite + 真处理器 + 真 SQL 目录**跑（与 {@code PlanHookTests} / {@code BoardImportTests} 同法）。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
class DefectCrudTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.create.insert")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        // 测试流程规范引擎依赖 kernel SQL 目录与 pm_policy_* 表（内核启动时建表，此处在测试库里补齐）
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        // T-17b：policy 键迁插件源，defect 评估经插件源（未装载＝放行）
        if (!SqlCatalog.keys().contains("policy.profile.list")) {
            SqlCatalog.loadText("policy", Files.readString(
                    Path.of("app/backend/src/main/resources/modules/policy/sql/policy.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-crud-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("defect.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/defect/db/migration/V1__defect_init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/modules/policy/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshScope() {
        db.execute("delete from m11_defect_transition");
        db.execute("delete from m11_defect");
    }

    private static ScriptContext context(Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> envelope(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static long create(String title) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        return ((Number) data(new DefectCreate().handle(context(null, body))).get("id")).longValue();
    }

    @Test
    void createDefaultsSeverityPriorityAndStatus() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "登录返回 500");
        Map<String, Object> created = data(new DefectCreate().handle(context(null, body)));
        assertNotNull(created.get("id"));
        assertEquals("NEW", created.get("status"));

        @SuppressWarnings("unchecked")
        Map<String, Object> row = (Map<String, Object>) db.one(
                "select title, severity, priority, status, reporter from m11_defect where id = ?",
                List.of(created.get("id")));
        assertEquals("登录返回 500", row.get("title"));
        assertEquals("一般", row.get("severity"), "严重程度缺省「一般」");
        assertEquals("MEDIUM", row.get("priority"), "优先级缺省 MEDIUM");
        assertEquals("NEW", row.get("status"));
        assertEquals("alice", row.get("reporter"), "报了人取当前用户");
    }

    @Test
    void createWithBlankTitleIsRejected() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "   ");
        assertEquals(1001, envelope(new DefectCreate().handle(context(null, body))).get("code"));
    }

    @Test
    void transitionFollowsStateMachineAndRecordsHistory() {
        long id = create("支付超时");

        Map<String, Object> ok = data(new DefectTransition().handle(
                context(Map.of("id", String.valueOf(id)),
                        Map.of("targetStatus", "ASSIGNED", "comment", "指派给张三"))));
        assertEquals("ASSIGNED", ok.get("status"));
        assertEquals("NEW", ok.get("fromStatus"));
        assertEquals(1, db.count("select count(*) from m11_defect_transition where defect_id = ?", List.of(id)),
                "应记一条流转历史");
    }

    @Test
    void illegalTransitionIsRejectedAndMissingIsNotFound() {
        long id = create("越权流转");
        // ASSIGNED 之前不能直接到 CLOSED（NEW 只能到 ASSIGNED）
        ApiException ex = assertThrows(ApiException.class, () -> new DefectTransition().handle(
                context(Map.of("id", String.valueOf(id)), Map.of("targetStatus", "CLOSED"))));
        assertEquals(409, ex.getHttpStatus());
        assertEquals(1005, ex.getCode());
        assertEquals("M11_STATE_ILLEGAL", ex.getErrorCode());
        // 不存在的缺陷
        assertEquals(1004, envelope(new DefectTransition().handle(
                context(Map.of("id", "999999"), Map.of("targetStatus", "ASSIGNED")))).get("code"));
    }
}
