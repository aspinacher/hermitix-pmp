package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文档解析预览（S-109，27 册 §3.4）：POST .../surveys/{id}/parse 的处理器层测试。
 *
 * <p>parse 与写入分开：解析只回预览、不落库。钉住五件事：① 缺 fileContent 1001 /
 * 坏 base64 或坏 docx 1002；② regex 规则（捕获组 1 优先）；③ section 规则（标题关键词
 * 定位块）；④ table 规则（表头列名定位）；⑤ transform 链（trim / strip_unit / map:{A→B}）
 * 与禁用规则不参跑。**随批修复 S-315**：`spec-performance.surveyRule.listEnabled` 键
 * 缺失（handler 引用而目录里从未登记——parse 接口一调即 500，此前无任何测试触达）。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class SurveyParseTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.surveyRule.listEnabled")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("survey-parse-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("spt.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from perf_survey_rule", List.of());
    }

    /** 建一个带规则工作空间的上下文（projectId=7）。 */
    private static ScriptContext ctx(long surveyId) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.path = "/api/v1/surveys/" + surveyId + "/parse";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(surveyId));
        request.params = new LinkedHashMap<>();
        ctx.request = request;
        ctx.project = new LinkedHashMap<>();
        ctx.project.put("id", 7L);
        ctx.project.put("slug", "pay");
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> call(ScriptContext ctx, Map<String, Object> body) {
        ctx.request.body = new LinkedHashMap<>(body);
        return (Map<String, Object>) new SurveyParse().handle(ctx);
    }

    /** 现建一份 docx：段落 + 表格，base64 编码（测试内闭合，无夹具文件）。 */
    private static String docx(Supplier<XWPFDocument> builder) throws Exception {
        try (XWPFDocument doc = builder.get()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return Base64.getEncoder().encodeToString(out.toByteArray());
        }
    }

    private static void rule(String name, String kind, String expr, String fieldKey,
                             String extract, String transform, int enabled) {
        db.execute("insert into perf_survey_rule (project_id, name, match_kind, match_expr, target_field_key,"
                        + " extract, transform, order_index, enabled) values (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                java.util.Arrays.asList(7L, name, kind, expr, fieldKey, extract, transform, 0, enabled));
    }

    @Test
    void 缺fileContent拒绝() {
        Map<String, Object> env = call(ctx(1), Map.of());
        assertEquals(1001, env.get("code"));
        assertTrue(String.valueOf(env.get("message")).contains("fileContent"));
    }

    @Test
    void 坏base64或坏docx回1002() {
        Map<String, Object> env = call(ctx(1), Map.of("fileContent", "not-base64!!"));
        assertEquals(1002, env.get("code"), "坏 base64 走解析失败 1002");
        String bogus = Base64.getEncoder().encodeToString("不是 docx 的内容".getBytes(StandardCharsets.UTF_8));
        Map<String, Object> env2 = call(ctx(1), Map.of("fileContent", bogus));
        assertEquals(1002, env2.get("code"), "非 docx 内容解析失败 1002");
    }

    @Test
    void regex规则捕获组1优先() throws Exception {
        rule("并发数", "regex", "并发[：:]\\s*(\\d+)", "concurrency", "first_text", null, 1);
        String b64 = docx(() -> {
            XWPFDocument doc = new XWPFDocument();
            XWPFParagraph p = doc.createParagraph();
            p.createRun().setText("目标并发： 500（推荐）");
            return doc;
        });
        Map<String, Object> env = call(ctx(1), Map.of("fileContent", b64));
        assertEquals(0, env.get("code"));
        Map<String, Object> data = (Map<String, Object>) env.get("data");
        List<Map<String, Object>> previews = data == null ? List.of()
                : (List<Map<String, Object>>) data.get("previews");
        assertEquals(1, previews.size(), "regex 命中一条预览");
        assertEquals("concurrency", previews.get(0).get("fieldKey"));
        assertEquals("500", previews.get(0).get("valueText"), "捕获组 1 优先（只取数字）");
        assertEquals("DOC", previews.get(0).get("origin"));
    }

    @Test
    void section规则定位标题块() throws Exception {
        rule("压测目标", "section", "测试目标", "goal_text", "first_text", "trim", 1);
        String b64 = docx(() -> {
            XWPFDocument doc = new XWPFDocument();
            doc.createParagraph().createRun().setText("一、测试目标");
            doc.createParagraph().createRun().setText("验证系统在 3000 并发下的响应时间达标。");
            doc.createParagraph().createRun().setText("本节其余内容略。");
            return doc;
        });
        Map<String, Object> env = call(ctx(1), Map.of("fileContent", b64));
        assertEquals(0, env.get("code"));
        List<Map<String, Object>> previews = (List<Map<String, Object>>) ((Map<String, Object>) env.get("data")).get("previews");
        assertEquals(1, previews.size());
        assertTrue(String.valueOf(previews.get(0).get("valueText")).contains("3000 并发"), "取标题后的文本块");
        assertEquals("文档「测试目标」节", previews.get(0).get("originRef"));
    }

    @Test
    void table规则按表头列名抽取() throws Exception {
        rule("指标列", "table", "指标", "metric_values", "first_text", "strip_unit", 1);
        String b64 = docx(() -> {
            XWPFDocument doc = new XWPFDocument();
            XWPFTable table = doc.createTable(3, 2);
            table.getRow(0).getCell(0).setText("场景");
            table.getRow(0).getCell(1).setText("指标(TPS)");
            table.getRow(1).getCell(0).setText("登录");
            table.getRow(1).getCell(1).setText("1200 TPS");
            table.getRow(2).getCell(0).setText("支付");
            table.getRow(2).getCell(1).setText("800 个/秒");
            return doc;
        });
        Map<String, Object> env = call(ctx(1), Map.of("fileContent", b64));
        assertEquals(0, env.get("code"));
        List<Map<String, Object>> previews = (List<Map<String, Object>>) ((Map<String, Object>) env.get("data")).get("previews");
        assertEquals(1, previews.size());
        String value = String.valueOf(previews.get(0).get("valueText"));
        assertTrue(value.contains("1200") && value.contains("800"), "抽该列前几行值");
        assertTrue(!value.contains("TPS") && !value.contains("个"), "strip_unit 去常见单位");
        assertEquals("文档表格「指标」列", previews.get(0).get("originRef"));
    }

    @Test
    void map转换与禁用规则不参跑() throws Exception {
        rule("结论映射", "regex", "结论[：:]\\s*(\\S+)", "conclusion", "first_text",
                "trim;map:{通过→PASSED,不通过→FAILED}", 1);
        rule("停用规则", "regex", " never-match-marker ", "x", "first_text", null, 0);
        String b64 = docx(() -> {
            XWPFDocument doc = new XWPFDocument();
            doc.createParagraph().createRun().setText("结论：通过");
            return doc;
        });
        Map<String, Object> env = call(ctx(1), Map.of("fileContent", b64));
        assertEquals(0, env.get("code"));
        List<Map<String, Object>> previews = (List<Map<String, Object>>) ((Map<String, Object>) env.get("data")).get("previews");
        assertEquals(1, previews.size(), "停用规则不参跑");
        assertEquals("PASSED", previews.get(0).get("valueText"), "map:{A→B} 映射生效");
    }

    @Test
    void 无命中规则回空预览不报错() throws Exception {
        rule("不命中", "regex", "zzz-never-appears", "x", "first_text", null, 1);
        String b64 = docx(() -> {
            XWPFDocument doc = new XWPFDocument();
            doc.createParagraph().createRun().setText("普通内容");
            return doc;
        });
        Map<String, Object> env = call(ctx(1), Map.of("fileContent", b64));
        assertEquals(0, env.get("code"), "无命中是正常情形（空预览）");
        List<Map<String, Object>> previews = (List<Map<String, Object>>) ((Map<String, Object>) env.get("data")).get("previews");
        assertEquals(0, previews.size());
    }
}
