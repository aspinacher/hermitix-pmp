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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 缺陷状态机（{@link DefectStates}）与可用流转 {@link DefectTransitions}
 * （`GET .../defects/{id}/transitions`）：真 SQLite（插件 `defect`）+ 真 SQL 目录。
 *
 * <p>状态机是**服务端唯一一份**（前端据此渲染按钮），故逐状态钉死「当前 → 可选目标 + 按钮文案」；
 * 未知 / 空状态一律回空表（不留可点按钮）。流转接口按 `defect.common.defectStatus` 取当前状态，取不到即 1004。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DefectStateMachineTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.common.defectStatus")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-states-test");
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

    // ── 状态机（纯逻辑）──────────────────────────────────────────────────

    @Test
    void newCanOnlyBeAssigned() {
        assertEquals(List.of("ASSIGNED"), targets("NEW"));
        assertEquals("指派", label("NEW", 0));
    }

    @Test
    void linearChainThroughAssignFixVerify() {
        assertEquals(List.of("FIXING"), targets("ASSIGNED"));
        assertEquals(List.of("VERIFIED"), targets("FIXING"));
    }

    @Test
    void verifiedCanCloseOrReopen() {
        assertEquals(List.of("CLOSED", "REOPENED"), targets("VERIFIED"));
        assertEquals("关闭", label("VERIFIED", 0));
        assertEquals("重新打开", label("VERIFIED", 1));
    }

    @Test
    void reopenedCanBeReassigned() {
        assertEquals(List.of("ASSIGNED"), targets("REOPENED"));
    }

    @Test
    void unknownOrNullStatusHasNoTransitions() {
        assertTrue(DefectStates.transitionsOf(null).isEmpty());
        assertTrue(DefectStates.transitionsOf("").isEmpty());
        assertTrue(DefectStates.transitionsOf("CLOSED").isEmpty(), "终态无出边");
        assertTrue(DefectStates.transitionsOf("WHATEVER").isEmpty());
    }

    // ── 流转接口 ────────────────────────────────────────────────────────

    @Test
    void transitionsEndpointReadsCurrentStatusAndRejectsMissing() {
        long id = defect("甲");
        List<Map<String, Object>> rows = rows(transitions(id));
        assertEquals(1, rows.size());
        assertEquals("ASSIGNED", rows.get(0).get("targetStatus"));

        db.execute("update m11_defect set status = 'VERIFIED' where id = ?", Arrays.asList(id));
        assertEquals(List.of("CLOSED", "REOPENED"), targetsFrom(transitions(id)));

        assertEquals(1004, code(transitions(999999L)), "缺陷不存在");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static List<String> targets(String status) {
        return DefectStates.transitionsOf(status).stream().map(m -> m.get("targetStatus")).toList();
    }

    private static String label(String status, int index) {
        return DefectStates.transitionsOf(status).get(index).get("label");
    }

    private static List<String> targetsFrom(Object raw) {
        return rows(raw).stream().map(m -> String.valueOf(m.get("targetStatus"))).toList();
    }

    private static long defect(String title) {
        return db.insert("insert into m11_defect (project_id, work_type, title, severity, status, is_deleted,"
                        + " create_time, update_time) values (?, ?, ?, '一般', 'NEW', 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                Arrays.asList(PROJECT, TYPE, title));
    }

    private static Object transitions(long id) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(id));
        request.params = new LinkedHashMap<>();
        request.body = new LinkedHashMap<>();
        ctx.request = request;
        return new DefectTransitions().handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
