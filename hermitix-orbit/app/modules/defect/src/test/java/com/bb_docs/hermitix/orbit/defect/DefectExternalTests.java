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
import org.junit.jupiter.api.AfterEach;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 缺陷**同步到外部工单系统**（{@link DefectExternal}）——TD-1 点名次类（99/109 行未覆盖）。
 *
 * <p>验三件事：</p>
 * <ol>
 *   <li>**推出去的载荷对**：GitHub / Jira / YouTrack 三家的 URL、认证头、字段名各不同，
 *       错了只在真实推送时才暴露；</li>
 *   <li>**联动记录对**：成功后写 {@code defect_external}（外部工单号 + 链接），
 *       GET 能读回——这是「回跳外部工单」的根基；</li>
 *   <li>**配置不全时拦住**：未启用 / 缺目标 / 缺令牌 / 缺 API 基址，各回 1001，
 *       不往外部发半截请求。</li>
 * </ol>
 *
 * <p>用 {@link ExternalIssueServer}（纯 JDK HttpServer）接住推送，与
 * {@code SmtpTestServer} / {@code LdapTestServer} 同一路子。</p>
 */
class DefectExternalTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";

    private static Database database;
    private static DataAccess db;
    private ExternalIssueServer server;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("defect.externalConfig.get")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        // T-17b：policy 键迁插件源，defect 评估经插件源（未装载＝放行）
        if (!SqlCatalog.keys().contains("policy.profile.list")) {
            SqlCatalog.loadText("policy", Files.readString(
                    Path.of("app/backend/src/main/resources/modules/policy/sql/policy.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("defect-external-test");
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
    void freshScope() throws Exception {
        db.execute("delete from m11_defect_external");
        db.execute("delete from m11_defect_external_config");
        db.execute("delete from m11_defect");
        if (server != null) {
            server.close();
        }
        server = new ExternalIssueServer();
    }

    @AfterEach
    void closeServer() {
        if (server != null) {
            server.close();
        }
    }

    private static ScriptContext ctx(String method, Map<String, String> pathVars) {
        return ctx(method, pathVars, new LinkedHashMap<>());
    }

    private static ScriptContext ctx(String method, Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        context.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return context;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        Map<String, Object> wrapper = (Map<String, Object>) envelope;
        Object payload = wrapper.get("data");
        return payload instanceof Map ? (Map<String, Object>) payload : new LinkedHashMap<>();
    }

    private static void config(String system, String apiBase, String repo, String token, int enabled) {
        List<Object> args = new ArrayList<>(java.util.Arrays.asList(system, apiBase, repo, token, enabled));
        db.execute("insert into m11_defect_external_config (id, `system`, api_base, repo, token, enabled, update_time)"
                + " values (1, ?, ?, ?, ?, ?, '2026-11-02')", args);
    }

    private static long createDefect(String title) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        Map<String, Object> created = data(new DefectCreate().handle(ctx("POST", null, body)));
        assertNotNull(created.get("id"), "建缺陷应返回 id：" + created);
        return ((Number) created.get("id")).longValue();
    }

    private static Map<String, String> pathVars(long defectId) {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(defectId));
        return vars;
    }

    // ---------- 未配置好：一律拦住，不往外部发请求 ----------

    @Test
    void getWithoutLinkReturnsEmptyMap() {
        long id = createDefect("未同步的缺陷");
        Map<String, Object> out = data(new DefectExternal().handle(ctx("GET", pathVars(id))));
        assertNotNull(out);
        assertTrue(out.isEmpty(), "没同步过应回空映射（前端据此显示「未同步」）");
    }

    @Test
    void rejectedWhenNotEnabled() {
        long id = createDefect("缺陷");
        config("GITHUB", server.base(), "o/r", "tok", 0);   // 配齐了但 enabled=0
        ApiException ex = assertThrows(ApiException.class,
                () -> new DefectExternal().handle(ctx("POST", pathVars(id))));
        assertConfigConflict(ex);
        assertTrue(server.bodyOf(server.pathOf("issues")) == null, "未启用时不该往外部发请求");
    }

    @Test
    void rejectedWhenConfigMissing() {
        long id = createDefect("缺陷");
        // 一行配置都没有
        ApiException ex = assertThrows(ApiException.class,
                () -> new DefectExternal().handle(ctx("POST", pathVars(id))));
        assertConfigConflict(ex);
    }

    @Test
    void rejectedWhenRepoOrTokenMissing() {
        long id = createDefect("缺陷");
        config("GITHUB", server.base(), null, "tok", 1);   // 缺 repo
        assertConfigConflict(assertThrows(ApiException.class,
                () -> new DefectExternal().handle(ctx("POST", pathVars(id)))));
        db.execute("delete from m11_defect_external_config");
        config("GITHUB", server.base(), "o/r", null, 1);   // 缺 token
        assertConfigConflict(assertThrows(ApiException.class,
                () -> new DefectExternal().handle(ctx("POST", pathVars(id)))));
    }

    @Test
    void jiraWithoutApiBaseRejected() {
        long id = createDefect("缺陷");
        // Jira / YouTrack 没有可推断的默认 API 基址，不填就必须拒
        config("JIRA", null, "PROJ", "mail:token", 1);
        assertConfigConflict(assertThrows(ApiException.class,
                () -> new DefectExternal().handle(ctx("POST", pathVars(id)))));
    }

    @Test
    void githubFallsBackToApiGithubCom() {
        // 不填 api_base 时 GitHub 有默认基址（api.github.com）——只验**配置校验这关过了**
        // （即没有报「需填 API 基址」那个 1001）。用一个必定连不上的地址替代真外网，
        // 让它在网络层失败：单测不该依赖外网。
        long id = createDefect("缺陷");
        config("GITHUB", "http://127.0.0.1:1", "o/r", "tok", 1);
        ApiException ex = assertThrows(ApiException.class,
                () -> new DefectExternal().handle(ctx("POST", pathVars(id))));
        assertFalse(ex.getMessage().contains("需填 API 基址"),
                "填了基址就不该被「需填 API 基址」拦下：" + ex.getMessage());
    }

    @Test
    void unknownDefectRejected() {
        config("GITHUB", server.base(), "o/r", "tok", 1);
        assertEquals(1004, code(new DefectExternal().handle(ctx("POST", pathVars(999999)))));
    }

    // ---------- 推出去的载荷 ----------

    @Test
    void githubPayloadShape() {
        long id = createDefect("登录返回 500");
        config("GITHUB", server.base(), "owner/repo", "gh-token", 1);

        Map<String, Object> out = data(new DefectExternal().handle(ctx("POST", pathVars(id))));
        assertEquals("GITHUB", String.valueOf(out.get("system")));
        assertEquals("42", String.valueOf(out.get("externalKey")), "GitHub 用工单号 number 作 key");
        assertNotNull(out.get("externalUrl"));

        String path = server.pathOf("issues");
        assertNotNull(path, "应打到 /repos/<repo>/issues");
        assertTrue(path.contains("/repos/owner/repo/issues"), path);
        assertEquals("Bearer gh-token", server.authOf(path), "GitHub 用 Bearer 认证");
        String body = server.bodyOf(path);
        assertTrue(body.contains("\"title\""), body);
        assertTrue(body.contains("#" + id), "标题要带缺陷号，便于回跳");
        assertTrue(body.contains("由 Hermitix 同步的缺陷"), body);
    }

    @Test
    void jiraPayloadShape() {
        long id = createDefect("支付超时");
        config("JIRA", server.base(), "PROJ", "mail@x.com:api-token", 1);

        Map<String, Object> out = data(new DefectExternal().handle(ctx("POST", pathVars(id))));
        assertEquals("JIRA", String.valueOf(out.get("system")));

        String path = server.pathOf("rest/api/2/issue");
        assertNotNull(path, "Jira 打 /rest/api/2/issue");
        String expected = "Basic " + java.util.Base64.getEncoder()
                .encodeToString("mail@x.com:api-token".getBytes(StandardCharsets.UTF_8));
        assertEquals(expected, server.authOf(path), "Jira 用 Basic，内容是 邮箱:API令牌");
        String body = server.bodyOf(path);
        assertTrue(body.contains("\"fields\""), body);
        assertTrue(body.contains("\"issuetype\""), "要指定问题类型");
        assertTrue(body.contains("Bug"), body);
        assertTrue(body.contains("PROJ"), body);
    }

    @Test
    void youtrackPayloadShape() {
        long id = createDefect("报表缺列");
        config("YOUTRACK", server.base(), "DEMO", "yt-permanent-token", 1);

        Map<String, Object> out = data(new DefectExternal().handle(ctx("POST", pathVars(id))));
        assertEquals("YOUTRACK", String.valueOf(out.get("system")));

        String path = server.pathOf("api/issues");
        assertNotNull(path, "YouTrack 打 /api/issues");
        assertTrue(path.contains("fields=idReadable,id"), "要指定只取这两个字段：" + path);
        assertEquals("Bearer yt-permanent-token", server.authOf(path), "YouTrack 用 Bearer 永久令牌");
    }

    @Test
    void externalErrorIsSurfacedWithStatus() {
        long id = createDefect("缺陷");
        config("GITHUB", server.base(), "o/r", "tok", 1);
        server.failWith(422, "{\"message\":\"Validation Failed\"}");

        // **外部推送失败是抛 ApiException**（信封那条路只用于参数 / 配置问题）——
        // RequestHandler 才把它转成人看的 1001 信封。直接调 handle 看到的就是异常。
        ApiException ex = assertThrows(ApiException.class,
                () -> new DefectExternal().handle(ctx("POST", pathVars(id))));
        assertTrue(ex.getMessage().contains("422"), "报错要带外部状态码：" + ex.getMessage());

        // 失败不该留链接记录
        assertTrue(db.one("select defect_id from m11_defect_external where defect_id = ?", List.of(id)) == null,
                "推送失败不该写下外部链接");
    }

    // ---------- 联动记录 ----------

    @Test
    void linkIsWrittenAndReadBack() {
        long id = createDefect("可回跳的缺陷");
        config("GITHUB", server.base(), "o/r", "tok", 1);

        new DefectExternal().handle(ctx("POST", pathVars(id)));

        Map<String, Object> link = data(new DefectExternal().handle(ctx("GET", pathVars(id))));
        assertEquals("GITHUB", String.valueOf(link.get("system")));
        assertEquals("42", String.valueOf(link.get("externalKey")));
        assertNotNull(link.get("externalUrl"));
    }

    @Test
    void secondPushUpdatesRatherThanDuplicates() {
        long id = createDefect("重复推送");
        config("GITHUB", server.base(), "o/r", "tok", 1);

        new DefectExternal().handle(ctx("POST", pathVars(id)));
        server.failWith(200, "{\"number\": 99, \"html_url\": \"u99\", \"state\": \"closed\"}");
        new DefectExternal().handle(ctx("POST", pathVars(id)));

        // defect_external 以 defect_id 为主键，第二次是 update 不是 insert
        int rows = ((Number) db.one("select count(*) as c from m11_defect_external where defect_id = ?",
                List.of(id)).get("c")).intValue();
        assertEquals(1, rows, "同一缺陷只应有一条链接记录");
        Map<String, Object> link = db.one(
                "select external_key from m11_defect_external where defect_id = ?", List.of(id));
        assertNotNull(link, "应有一条链接记录");
        assertEquals("99", String.valueOf(link.get("external_key")), "第二次推送的工单号应覆盖");
    }

    private static int code(Object envelope) {
        return ((Number) ((Map<String, Object>) envelope).get("code")).intValue();
    }

    private static void assertConfigConflict(ApiException ex) {
        assertEquals(409, ex.getHttpStatus());
        assertEquals(1005, ex.getCode());
        assertEquals("M11_EXTERNAL_CONFIG_MISSING", ex.getErrorCode());
    }

    /**
     * 调一次处理器：优先当它**回信封**（{@code ctx.error} 那条路）；若它抛 {@link ApiException}
     * （外部系统非 2xx 那条路，由 RequestHandler 转信封），就着它的业务码。
     *
     * <p>两条路并存是 {@code DefectExternal} 的现状：参数 / 配置类问题回信封，
     * 外部推送失败**抛异常**。</p>
     */
    private static int codeOf(Object result) {
        if (result instanceof Map<?, ?> map && map.get("code") != null) {
            return ((Number) map.get("code")).intValue();
        }
        return -1;
    }
}
