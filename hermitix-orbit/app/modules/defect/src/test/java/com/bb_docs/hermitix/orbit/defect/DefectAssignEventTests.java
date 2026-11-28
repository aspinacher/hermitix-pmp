package com.bb_docs.hermitix.orbit.defect;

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
 * 缺陷的**指派事件**（S-206）：建/改时负责人变成某人，就广播一条 `defect.changed` + `eventType=ASSIGNED`
 * （载荷带 `assigneeId` 与 `actorId`）——通知插件据此把站内消息发给被指派人。
 *
 * <p>发布方只如实广播「负责人变成了谁」；「自己指派给自己不发」由订阅方按 `actorId` 判定。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class DefectAssignEventTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    private record Published(String event, Map<String, Object> payload) {
    }

    private static final List<Published> published = new ArrayList<>();

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.common.assigneeId")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        // DefectCreate 走测试流程规范引擎（需内核 SQL 目录与 pm_policy_* 表）
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        // T-17b：policy 键迁插件源，defect 评估经插件源（未装载＝放行）
        if (!SqlCatalog.keys().contains("policy.profile.list")) {
            SqlCatalog.loadText("policy", Files.readString(
                    Path.of("app/backend/src/main/resources/modules/policy/sql/policy.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-assign-event-test");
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
    void clean() {
        published.clear();
        db.execute("delete from m11_defect_transition");
        db.execute("delete from m11_defect");
    }

    @Test
    void createWithAssigneePublishesAssigned() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "登录返回 500");
        body.put("assignee", "bob");
        body.put("assigneeId", 42);
        new DefectCreate().handle(context(body, null));

        Map<String, Object> assigned = lastAssigned();
        assertEquals(42, ((Number) assigned.get("assigneeId")).intValue());
        assertEquals(9, ((Number) assigned.get("actorId")).intValue(), "谁触发的");
        assertEquals("bob", assigned.get("assignee"));
        assertEquals("登录返回 500", assigned.get("title"));
        assertTrue(published.stream().anyMatch(p -> "CREATED".equals(p.payload().get("eventType"))),
                "「新建」与「指派」是两条事件");
    }

    @Test
    void createWithoutAssigneePublishesNoAssigned() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "无处理人");
        new DefectCreate().handle(context(body, null));
        assertFalse(hasAssigned());
    }

    @Test
    void updateReassigningPublishesAssigned() {
        long id = defect(null);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "改派");
        body.put("assignee", "bob");
        body.put("assigneeId", 42);
        new DefectUpdate().handle(context(body, id));
        assertEquals(42, ((Number) lastAssigned().get("assigneeId")).intValue());
    }

    @Test
    void updateKeepingSameAssigneeDoesNotRepublish() {
        long id = defect(42);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "改标题不改人");
        body.put("assignee", "bob");
        body.put("assigneeId", 42);
        new DefectUpdate().handle(context(body, id));
        assertFalse(hasAssigned(), "负责人没变，不重发");
    }

    @Test
    void updateClearingAssigneeDoesNotPublish() {
        long id = defect(42);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "取消处理人");
        body.put("assigneeId", "不是数字");
        new DefectUpdate().handle(context(body, id));
        assertFalse(hasAssigned(), "清空负责人不是「指派」");
    }

    @Test
    void verifiedPublishesCompatibilityAndDomainEvents() {
        long id = defect(null);
        db.execute("update m11_defect set status = 'FIXING' where id = ?", List.of(id));
        new DefectTransition().handle(context(Map.of("targetStatus", "VERIFIED", "comment", "回归通过"), id));

        assertTrue(published.stream().anyMatch(p -> p.event().equals("defect.changed")
                && p.payload().get("eventType").equals("TRANSITIONED")
                && p.payload().get("status").equals("VERIFIED")));
        Published verified = published.stream().filter(p -> p.event().equals("m11.defect.verified"))
                .findFirst().orElseThrow(() -> new AssertionError("缺少 m11.defect.verified"));
        assertEquals(id, ((Number) verified.payload().get("defectId")).longValue());
        assertEquals("FIXING", verified.payload().get("fromStatus"));
        assertEquals("VERIFIED", verified.payload().get("status"));
        assertEquals(9, ((Number) verified.payload().get("actorId")).intValue());
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static ScriptContext context(Map<String, Object> body, Long id) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", 9);
        user.put("username", "alice");
        ctx.user = user;
        ctx.events = (event, payload) -> published.add(new Published(event, payload));
        ServerRequest request = new ServerRequest();
        request.method = id == null ? "POST" : "PUT";
        request.pathVars = new LinkedHashMap<>();
        if (id != null) {
            request.pathVars.put("id", String.valueOf(id));
        }
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
    }

    private static long defect(Integer assigneeId) {
        return db.insert("insert into m11_defect (project_id, work_type, title, severity, status, assignee_id,"
                        + " is_deleted, create_time, update_time) values (?, ?, '甲', '一般', 'NEW', ?, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                Arrays.asList(PROJECT, TYPE, assigneeId));
    }

    private static boolean hasAssigned() {
        return published.stream().anyMatch(p -> "defect.changed".equals(p.event())
                && "ASSIGNED".equals(p.payload().get("eventType")));
    }

    private static Map<String, Object> lastAssigned() {
        return published.stream()
                .filter(p -> "defect.changed".equals(p.event())
                        && "ASSIGNED".equals(p.payload().get("eventType")))
                .reduce((a, b) -> b)
                .orElseThrow(() -> new AssertionError("没广播出 ASSIGNED 事件"))
                .payload();
    }
}
