package com.bb_docs.hermitix.orbit.ops;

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
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **动作引用制品**（S-234 P1）——把「制品 → 动作」这条断掉的链接上。
 *
 * <p>钉四件事：</p>
 * <ol>
 *   <li>动作保存时给了 {@code artifactId} ⇒ **令牌与文件名自动带进参数声明**（不用手抄）；</li>
 *   <li>动作引了制品 ⇒ **那个制品删不掉**（删除保护，跨插件读对方表）；</li>
 *   <li>给**不存在的制品** ⇒ 明确报错（1004），不静默存一个假引用；</li>
 *   <li>**后端渲染认 {@code defaultValue}**——此前只有前端读，绕过前端直调 API 时缺参不兜底，
 *       {@code {jar}} 原样留在命令里。</li>
 * </ol>
 *
 * <p><b>为什么这三条合起来才算数</b>：单加 {@code artifact_id} 列只是「记了个 id」——
 * 参数还得手抄、删制品照样能删、填错 id 也没人拦。三条都做了，这条关系才真的立得住。</p>
 *
 * @author aspinacher
 * @since 2026-11-10
 */
class ActionArtifactTests {

    private static final String BASE = "/api/v1/ops/actions";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("action.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/plugins/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        // 制品库插件的目录与表（P1 要跨插件引用 artifact.id）
        if (!SqlCatalog.keys().contains("artifact.detail")) {
            SqlCatalog.loadText("artifact", Files.readString(
                    Path.of("app/plugins/artifact/sql/artifact.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("action-artifact-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("action.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // S-309 R3-2：动作=ActionTemplate 资源（ops_resource 在 ops V2；V2 引用 executor_node；V4 全字段重同步）
        database.runScript(Files.readString(
                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V4__action_template_full.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/artifact/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from ops_resource where kind = 'ActionTemplate'");
        db.execute("delete from ops_action");
        db.execute("delete from artifact");
    }

    // ── ① 参数自动带出 ──────────────────────────────────────────────────

    @Test
    void selectingArtifactFillsTokenAndFilenameIntoParams() throws Exception {
        long artifactId = seedArtifact("disguiser.jar", "abc123token");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "部署挡板");
        body.put("command", "curl $URL/{token} -o {workDir}/{jar}");
        body.put("artifactId", artifactId);
        body.put("params", "[{\"name\":\"token\",\"required\":true},"
                + "{\"name\":\"jar\",\"required\":false}]");

        Map<String, Object> saved = data(call("POST", BASE, ctx(body)));
        assertNotNull(saved.get("id"), "动作应保存成功");

        String declarations = paramsOf(((Number) saved.get("id")).longValue());
        assertTrue(declarations.contains("abc123token"),
                "**令牌自动带进参数声明**（不用去制品库手抄）：" + declarations);
        assertTrue(declarations.contains("disguiser.jar"),
                "**文件名自动带进参数声明**：" + declarations);
    }

    /** 用户自己填的缺省值优先——自动带出只填空缺。 */
    @Test
    void userProvidedDefaultWinsOverEnrichment() throws Exception {
        long artifactId = seedArtifact("disguiser.jar", "abc123token");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "部署挡板");
        body.put("command", "curl {token}");
        body.put("artifactId", artifactId);
        body.put("params", "[{\"name\":\"token\",\"required\":true,\"defaultValue\":\"我自己的值\"}]");

        Map<String, Object> saved = data(call("POST", BASE, ctx(body)));
        String declarations = paramsOf(((Number) saved.get("id")).longValue());
        assertTrue(declarations.contains("我自己的值"), "用户的显式缺省值优先：" + declarations);
        assertTrue(!declarations.contains("abc123token"), "不覆盖用户填的值：" + declarations);
    }

    // ── ② 引用保护：制品删不掉 ──────────────────────────────────────────

    @Test
    void artifactReferencedByActionCannotBeDeleted() {
        long artifactId = seedArtifact("disguiser.jar", "abc123token");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "部署挡板");
        body.put("command", "curl {token}");
        body.put("artifactId", artifactId);
        call("POST", BASE, ctx(body));

        // 制品库那边：这条引用要拦住删除
        int deleted = deleteArtifactCode(artifactId);
        assertEquals(1005, deleted, "被动作引用的制品删不掉（1005 资源冲突）");
    }

    // ── ③ 给不存在的制品 ⇒ 明确报错 ─────────────────────────────────────

    @Test
    void referencingMissingArtifactIsRejected() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "部署挡板");
        body.put("command", "curl {token}");
        body.put("artifactId", 999999);
        assertEquals(1004, code(call("POST", BASE, ctx(body))), "引用不存在的制品 → 1004");
    }

    // ── ④ 后端渲染认 defaultValue ───────────────────────────────────────

    /**
     * **后端兜底缺省值**（S-234 P1）。
     *
     * <p>此前 {@code defaultValue} **只有前端读**（前端填进 params 再提交），
     * 后端渲染完全不看 ⇒ <b>绕过前端直调 API 时缺参不兜底</b>，
     * {@code {jar}} 原样留在命令里（内置动作的参数声明里明明写着 defaultValue）。</p>
     */
    @Test
    void renderFallsBackToDeclaredDefault() {
        String declarations = "[{\"name\":\"jar\",\"required\":false,\"defaultValue\":\"disguiser.jar\"}]";
        assertEquals("java -jar disguiser.jar",
                OpsSupport.render("java -jar {jar}", Map.of(), Map.of(), declarations),
                "调用方没给参数 ⇒ 用声明里的缺省值");
        assertEquals("java -jar 其他.jar",
                OpsSupport.render("java -jar {jar}", Map.of("jar", "其他.jar"), Map.of(), declarations),
                "调用方给了 ⇒ 用给的");
        assertEquals("java -jar ",
                OpsSupport.render("java -jar {jar}", Map.of("jar", ""), Map.of(), declarations),
                "**给了空串算「故意留空」**，不回落缺省（与前端 ?? 的语义对齐）");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    /** 造一条制品（真 token / 真文件名）。 */
    private static long seedArtifact(String filename, String token) {
        return db.insert("insert into artifact (category, name, filename, store_key, size_bytes, mime,"
                + " sha256, description, uploader, download_token, create_time, is_deleted)"
                + " values ('MOCK', ?, ?, ?, 1, 'application/java', 'sha', '', 'tester', ?, '2026-01-01 00:00:00', 0)",
                Arrays.asList(filename, filename, "artifacts/" + filename, token));
    }

    /** S-309 R3-2：动作=ActionTemplate 资源——params 读 spec JSON（H2 读回 byte[]/字符串都认）。 */
    private static String paramsOf(long id) throws Exception {
        Object raw = db.one("select spec as s from ops_resource where kind = 'ActionTemplate' and id = ?",
                List.of(id)).get("s");
        String text = raw instanceof byte[] bytes ? new String(bytes, StandardCharsets.UTF_8) : String.valueOf(raw);
        Map<String, Object> spec = new ObjectMapper().readValue(text, Map.class);
        return String.valueOf(spec.get("params"));
    }
    /** 走制品库的删除口（跨插件读 ActionTemplate 资源 spec 判引用）。 */
    private static int deleteArtifactCode(long artifactId) {
        ScriptContext ctx = new ScriptContext(db);
        ctx.user = Map.of("username", "admin", "roles", List.of("ADMIN"));
        ctx.request = new ServerRequest();
        ctx.request.method = "DELETE";
        ctx.request.path = "/api/v1/artifacts/" + artifactId;
        ctx.request.pathVars = new LinkedHashMap<>();
        ctx.request.pathVars.put("id", String.valueOf(artifactId));
        com.bb_docs.hermitix.orbit.artifact.ArtifactHandler handler =
                new com.bb_docs.hermitix.orbit.artifact.ArtifactHandler();
        Object raw = handler.handle(ctx);
        Object code = ((Map<?, ?>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    private static ScriptContext ctx(Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ctx.user = Map.of("username", "alice", "roles", List.of("ADMIN"));
        ctx.request = new ServerRequest();
        ctx.request.method = "POST";
        ctx.request.path = BASE;
        ctx.request.body = body;
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static Object call(String method, String path, ScriptContext ctx) {
        ctx.request.method = method;
        ctx.request.path = path;
        return new OpsActionHandler().handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static int code(Object envelope) {
        Object code = ((Map<String, Object>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
