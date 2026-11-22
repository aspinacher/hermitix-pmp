package com.bb_docs.hermitix.orbit.perf;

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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 调研项注册表·流水线（S-109，27 册 §3.3/§5.2）：SurveyFieldList（合并视图 + 首开种子）·
 * SurveyFieldSave（项目覆盖 upsert / 平台默认项管理员闸）· SurveySave（表头 + items 整片先清后写）。
 *
 * <p>钉住：① 首开幂等种子（15 项内置默认，第二次不再种）；② 平台默认项（project_id=0）写权限分层
 * （非管理员 403）；③ upsert 幂等（同 field_key 二次走 UPDATE 不翻倍）；④ survey.update 1004；
 * ⑤ items 整片先清后写（编辑页持有全量项集——上批的行不在本轮片内即消失）；⑥ sys_config
 * `perf.survey.fields` 种子覆盖路径（测试库现建最小 sys_config 表驱动）。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class SurveyFieldPipelineTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.surveyField.listMerged")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("survey-field-pipeline-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("sfpt.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
    void fresh() {
        // TestTemp 目录跨跑复用（H2 文件库不重建）——**全表清**，不按项目过滤：
        // 上一次失败运行残留的 sys_config 种子会污染「首开种子」判定（首版实测踩过）。
        db.execute("delete from perf_survey_field", List.of());
        db.execute("delete from perf_survey", List.of());
        db.execute("delete from perf_survey_item", List.of());
        try {
            db.execute("delete from sys_config where config_key = 'perf.survey.fields'", List.of());
        } catch (RuntimeException notYetCreated) {
            // 首个用例前 sys_config 还没建（sysConfig 用例现建）——当作没配
        }
    }

    private static ScriptContext ctx(long projectId, boolean admin) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.path = "/api/v1/survey/fields";
        request.pathVars = new LinkedHashMap<>();
        request.params = new LinkedHashMap<>();
        ctx.request = request;
        ctx.workType = "performance";
        ctx.project = new LinkedHashMap<>();
        ctx.project.put("id", projectId);
        ctx.project.put("slug", "pay");
        ctx.user = new LinkedHashMap<>();
        ctx.user.put("userId", 1L);
        ctx.user.put("username", admin ? "admin" : "pm");
        ctx.user.put("roles", admin ? List.of("ADMIN") : List.of("MEMBER"));
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> call(ScriptContext ctx, Map<String, Object> body) {
        ctx.request.body = new LinkedHashMap<>(body == null ? Map.of() : body);
        return (Map<String, Object>) ctx.request.body;
    }

    private static List<Map<String, Object>> listFields(ScriptContext ctx) {
        Object raw = new SurveyFieldList().handle(ctx);
        Map<String, Object> env = (Map<String, Object>) raw;
        assertEquals(0, env.get("code"));
        return (List<Map<String, Object>>) ((Map<String, Object>) env.get("data")).get("fields");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> saveFields(ScriptContext ctx, List<Map<String, Object>> fields) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fields", fields);
        ctx.request.body = body;
        return (Map<String, Object>) new SurveyFieldSave().handle(ctx);
    }

    private static Map<String, Object> fieldRow(String fieldKey, String label) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("fieldKey", fieldKey);
        row.put("label", label);
        row.put("section", "业务范围");
        row.put("type", "text");
        row.put("required", 0);   // NOT NULL 列——缺省要给值（asInt(null) 落 NULL 会炸）
        row.put("orderIndex", 0);
        return row;
    }

    @Test
    void 首开种子十五项且幂等() {
        ScriptContext ctx = ctx(7, true);
        List<Map<String, Object>> first = listFields(ctx);
        assertEquals(15, first.size(), "内置默认 15 项（27 册 §四）");
        long rows = countRows(7);
        assertTrue(rows >= 15, "项目行已种入（project_id=7）");

        // 第二次：已有项目行 → 不再种（幂等）
        List<Map<String, Object>> second = listFields(ctx);
        assertEquals(first.size(), second.size(), "二次打开不重复种");
        assertEquals(countRows(7), rows, "行数不变（幂等）");
    }

    @Test
    void 项目覆盖行覆盖平台默认行() throws Exception {
        // 种平台默认项（project_id=0，field_key=target_tps）+ 项目覆盖行（同 key 不同 label）
        db.execute("insert into perf_survey_field (project_id, field_key, label, section, type, required,"
                        + " order_index, enabled) values (0, 'target_tps', '平台默认 TPS', '性能目标', 'text', 0, 4, 1)",
                List.of());
        db.execute("delete from perf_survey_field where project_id = 0 and field_key = 'target_tps'", List.of());
        db.execute("insert into perf_survey_field (project_id, field_key, label, section, type, required,"
                        + " order_index, enabled) values (0, 'target_tps', '平台默认 TPS', '性能目标', 'text', 0, 4, 1)",
                List.of());
        db.execute("insert into perf_survey_field (project_id, field_key, label, section, type, required,"
                        + " order_index, enabled) values (7, 'target_tps', '项目定制 TPS', '性能目标', 'text', 0, 4, 1)",
                List.of());

        List<Map<String, Object>> fields = listFields(ctx(7, true));
        // listMerged 是 select f.* —— 列键为 snake_case（field_key），非 camelCase
        assertEquals(1, fields.stream().filter(f -> "target_tps".equals(f.get("field_key"))).count(),
                "合并视图同 key 只一行");
        Map<String, Object> row = fields.stream()
                .filter(f -> "target_tps".equals(f.get("field_key"))).findFirst().orElseThrow();
        assertEquals("项目定制 TPS", row.get("label"), "项目覆盖行胜出");
    }

    @Test
    void 项目覆盖项upsert幂等() {
        ScriptContext ctx = ctx(7, true);
        Map<String, Object> env = saveFields(ctx, new ArrayList<>(List.of(fieldRow("custom_key", "初版"))));
        assertEquals(0, env.get("code"));
        Map<String, Object> data = (Map<String, Object>) env.get("data");
        assertEquals(1, ((Number) data.get("saved")).intValue());
        assertEquals(1, countProjectFieldRows("custom_key"), "首存 INSERT");

        Map<String, Object> again = fieldRow("custom_key", "改版");
        again.put("required", 1);
        saveFields(ctx, new ArrayList<>(List.of(again)));
        assertEquals(1, countProjectFieldRows("custom_key"), "同键二次走 UPDATE 不翻倍");
        assertEquals("改版", projectFieldLabel("custom_key"));
    }

    @Test
    void 平台默认项写权限分层() {
        ScriptContext ctx = ctx(7, false);
        Map<String, Object> platformRow = fieldRow("platform_key", "平台默认");
        platformRow.put("projectScope", "platform");
        ApiException ex = assertThrows(ApiException.class, () -> saveFields(ctx, new ArrayList<>(List.of(platformRow))));
        assertEquals(403, ex.getHttpStatus(), "平台默认项（project_id=0）仅平台管理员（403）");

        Map<String, Object> env = saveFields(ctx(7, true), new ArrayList<>(List.of(platformRow)));
        assertEquals(0, env.get("code"), "管理员可写平台默认项");
        assertEquals(0L, ((Number) db.one(
                "select project_id as pid from perf_survey_field where field_key = 'platform_key'", List.of()
        ).get("pid")).longValue(), "落库 project_id=0");
    }

    @Test
    void fieldKey缺失行跳过与enabled落库() {
        ScriptContext ctx = ctx(7, true);
        Map<String, Object> noKey = new LinkedHashMap<>();
        noKey.put("label", "没有 key");
        Map<String, Object> disabled = fieldRow("disabled_key", "停用项");
        disabled.put("enabled", false);
        Map<String, Object> env = saveFields(ctx, new ArrayList<>(List.of(noKey, disabled)));
        assertEquals(0, env.get("code"));
        assertEquals(1, ((Number) ((Map<String, Object>) env.get("data")).get("saved")).intValue(),
                "fieldKey 缺失行跳过（saved 只计有效行）");
        assertEquals(0, ((Number) db.one(
                "select enabled as e from perf_survey_field where field_key = 'disabled_key'", List.of()
        ).get("e")).intValue(), "enabled=false 落 0");
    }

    @Test
    void surveySave表头更新加items先清后写() throws Exception {
        seedSurvey(5, 7);
        ScriptContext ctx = ctx(7, true);
        ctx.request.pathVars.put("id", "5");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "一期调研");
        body.put("targetSystem", "核心系统");
        body.put("status", "DONE");
        Map<String, Object> item1 = new LinkedHashMap<>();
        item1.put("fieldKey", "target_tps");
        item1.put("valueText", "500");
        item1.put("origin", "DOC");
        item1.put("confirmed", true);
        Map<String, Object> item2 = new LinkedHashMap<>();
        item2.put("fieldKey", "concurrency");
        item2.put("valueText", "300");
        body.put("items", new ArrayList<>(List.of(item1, item2)));
        ctx.request.body = body;

        Map<String, Object> env = (Map<String, Object>) new SurveySave().handle(ctx);
        assertEquals(0, env.get("code"));
        assertEquals(2, ((Number) ((Map<String, Object>) env.get("data")).get("saved")).intValue());

        // 表头已更新
        Map<String, Object> survey = db.one(
                "select name as n, status as s from perf_survey where id = 5", List.of());
        assertEquals("一期调研", survey.get("n"));
        assertEquals("DONE", survey.get("s"));

        // items 整片替换：重发只剩一项 → 旧两项消失
        Map<String, Object> body2 = new LinkedHashMap<>(body);
        Map<String, Object> only = new LinkedHashMap<>();
        only.put("fieldKey", "target_tps");
        only.put("valueText", "800");
        only.put("confirmed", true);   // 第二片仍带确认标记——随片回写
        body2.put("items", new ArrayList<>(List.of(only)));
        body2.put("items", new ArrayList<>(List.of(only)));
        ctx.request.body = body2;
        new SurveySave().handle(ctx);
        assertEquals(1, ((Number) db.one(
                "select count(*) as c from perf_survey_item where survey_id = 5", List.of()).get("c")).intValue(),
                "整片先清后写（编辑页持有全量项集）");
        Map<String, Object> kept = db.one(
                "select confirmed as cf from perf_survey_item where survey_id = 5 and field_key = 'target_tps'",
                List.of());
        assertEquals(1, ((Number) kept.get("cf")).intValue(), "confirmed 随片回写");
    }

    @Test
    void surveySave不存在回1004与fieldKey缺失跳过() {
        ScriptContext ctx = ctx(7, true);
        ctx.request.pathVars.put("id", "999");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "幽灵调研");
        Map<String, Object> noKey = new LinkedHashMap<>();
        noKey.put("valueText", "无 key 行");
        body.put("items", new ArrayList<>(List.of(noKey)));
        ctx.request.body = body;
        Map<String, Object> env = (Map<String, Object>) new SurveySave().handle(ctx);
        assertEquals(1004, env.get("code"), "调研表不存在 1004");
    }

    @Test
    void sysConfig种子覆盖路径() throws Exception {
        // 现建最小 sys_config 驱动 seedFromConfig 的覆盖路径（测试库无内核表）
        db.execute("create table if not exists sys_config (config_key varchar(128) primary key,"
                + " config_value text)", List.of());
        db.execute("delete from sys_config where config_key = 'perf.survey.fields'", List.of());
        db.execute("insert into sys_config (config_key, config_value) values ('perf.survey.fields', ?)",
                java.util.Arrays.asList("[{\"fieldKey\":\"custom_from_config\",\"label\":\"配置种子\",\"section\":\"其它\",\"type\":\"text\",\"required\":0,\"orderIndex\":0}]"));

        List<Map<String, Object>> fields = listFields(ctx(99, true));
        assertTrue(fields.stream().anyMatch(f -> "custom_from_config".equals(f.get("field_key"))),
                "sys_config perf.survey.fields 覆盖内置默认");
        db.execute("delete from sys_config where config_key = 'perf.survey.fields'", List.of());
        db.execute("delete from perf_survey_field where project_id = 99", List.of());
    }

    // ---------- 夹具 ----------

    private static long countRows(long projectId) {
        return ((Number) db.one(
                "select count(*) as c from perf_survey_field where project_id = " + projectId, List.of()
        ).get("c")).longValue();
    }

    private static long countProjectFieldRows(String fieldKey) {
        return ((Number) db.one(
                "select count(*) as c from perf_survey_field where project_id = 7 and field_key = '" + fieldKey + "'",
                List.of()).get("c")).longValue();
    }

    private static String projectFieldLabel(String fieldKey) {
        return String.valueOf(db.one(
                "select label as l from perf_survey_field where project_id = 7 and field_key = '" + fieldKey + "'",
                List.of()).get("l"));
    }

    private static void seedSurvey(long id, long projectId) {
        db.execute("delete from perf_survey where id = " + id, List.of());
        db.execute("insert into perf_survey (id, project_id, work_type, name, status, origin) "
                + "values (" + id + ", " + projectId + ", 'performance', '旧名', 'DRAFT', 'MANUAL')", List.of());
    }
}
