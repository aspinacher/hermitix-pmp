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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 更新缺陷 {@link DefectUpdate}（`PUT .../defects/{id}`，需 `defect:manage`）：真 SQLite（插件 `defect`）+ 真 SQL 目录。
 *
 * <p>钉三件事：整体替换（提交的字段全覆盖）；**状态不在更新里改**——绕过状态机的口子必须堵死
 * （状态只能走流转接口）；空串 / 非数字的 id 一律按 null 存（前端会传空串）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DefectUpdateTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.update.update")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-update-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("defect.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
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
    }

    @Test
    void updateRejectsMissingAndBlankTitle() {
        assertEquals(1004, code(update(999999L, Map.of("title", "甲"))), "改不存在的");
        long id = defect("甲");
        assertEquals(1001, code(update(id, Map.of("title", "   "))), "空标题");
        assertEquals(1001, code(update(id, Map.of())), "缺标题");
    }

    @Test
    void updateReplacesEverySubmittedField() {
        long id = defect("旧标题");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "新标题");
        body.put("description", "描述");
        body.put("module", "支付");
        body.put("severity", "严重");
        body.put("priority", "HIGH");
        body.put("assignee", "张三");
        body.put("environment", "iOS");
        body.put("version", "1.2");
        body.put("category", "功能");
        body.put("assigneeId", 42);
        body.put("resolution", "已修复");
        body.put("source", "回归");
        body.put("reproChance", "必现");
        body.put("steps", "1. 点");
        body.put("expected", "成功");
        body.put("actual", "失败");
        body.put("fixVersion", "1.3");
        body.put("dueDate", "2026-12-01");
        body.put("tags", "smoke,login");

        assertEquals(id, ((Number) data(update(id, body)).get("id")).longValue());

        Map<String, Object> row = db.one("select title, description, module, severity, priority, assignee,"
                + " environment, version, category, assignee_id as \"assigneeId\", resolution, source,"
                + " repro_chance as \"reproChance\", steps, expected, actual, fix_version as \"fixVersion\","
                + " due_date as \"dueDate\", tags from m11_defect where id = ?", List.of(id));
        assertEquals("新标题", row.get("title"));
        assertEquals("描述", row.get("description"));
        assertEquals("支付", row.get("module"));
        assertEquals("严重", row.get("severity"));
        assertEquals("HIGH", row.get("priority"));
        assertEquals("张三", row.get("assignee"));
        assertEquals("iOS", row.get("environment"));
        assertEquals("1.2", row.get("version"));
        assertEquals("功能", row.get("category"));
        assertEquals(42, ((Number) row.get("assigneeId")).intValue(), "处理人成员 id");
        assertEquals("已修复", row.get("resolution"));
        assertEquals("回归", row.get("source"));
        assertEquals("必现", row.get("reproChance"));
        assertEquals("1. 点", row.get("steps"));
        assertEquals("成功", row.get("expected"));
        assertEquals("失败", row.get("actual"));
        assertEquals("1.3", row.get("fixVersion"));
        assertEquals("2026-12-01", row.get("dueDate"));
        assertEquals("smoke,login", row.get("tags"));
    }

    @Test
    void emptyStringAndNonNumericAssigneeBecomeNull() {
        long id = defect("甲");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "甲");
        body.put("description", "");
        body.put("category", "");
        body.put("assigneeId", "不是数字");
        body.put("tags", "");

        update(id, body);
        Map<String, Object> row = db.one("select description, category, assignee_id as \"assigneeId\", tags"
                + " from m11_defect where id = ?", List.of(id));
        // 实测：只有 category / resolution / 结构性字段（tags 等）过 DefectSupport.text() 归一空串为 null；
        // 主字段（title / description / module …）是**原样写入**，空串仍是空串（读出来都是「没内容」，无碍）。
        assertEquals("", row.get("description"), "description 原样写入，空串保留");
        assertNull(row.get("category"), "category 过 text() → 空串归一为 null");
        assertNull(row.get("assigneeId"), "非数字处理人 id 按 null");
        assertNull(row.get("tags"), "tags 过 text() → null");
    }

    @Test
    void updateDoesNotChangeStatus() {
        long id = defect("甲");
        db.execute("update m11_defect set status = 'ASSIGNED' where id = ?", Arrays.asList(id));

        update(id, Map.of("title", "改标题不改状态"));
        assertEquals("ASSIGNED", db.one("select status from m11_defect where id = ?", List.of(id)).get("status"),
                "更新不碰状态——状态只能走流转接口");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long defect(String title) {
        return db.insert("insert into m11_defect (project_id, work_type, title, severity, status, is_deleted,"
                        + " create_time, update_time) values (?, ?, ?, '一般', 'NEW', 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                Arrays.asList(PROJECT, TYPE, title));
    }

    private static Object update(long id, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "PUT";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(id));
        request.params = new LinkedHashMap<>();
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return new DefectUpdate().handle(ctx);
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
