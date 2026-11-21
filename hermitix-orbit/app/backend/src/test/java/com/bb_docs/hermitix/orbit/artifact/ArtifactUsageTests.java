package com.bb_docs.hermitix.orbit.artifact;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.web.MultiPartForm;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **制品的引用保护**（S-234 P0）——「删之前先看清谁在用」。
 *
 * <p><b>钉住的行为</b>：</p>
 * <ol>
 *   <li>制品被**压测引擎安装包**引用 ⇒ 删不掉（1005），并说清被谁用着；</li>
 *   <li>制品被**挡板实例**绑定为运行时 ⇒ 删不掉（1005）；</li>
 *   <li>引用方插件**没启用**（表不存在）⇒ **仍可删**——判据缺席 ≠ 有引用，不误伤；</li>
 *   <li>没有任何引用 ⇒ 照旧能删（软删，行保留、令牌失效）。</li>
 * </ol>
 *
 * <p><b>修前必红</b>：三条保护落地前，删除口只有「制品在不在」一个判据，
 * 删了就是删了——挡板照样显示「制品 #N」像是完好的，真正部署时才报「没有下载令牌」。</p>
 *
 * <p><b>本类只造「引用方表」</b>（{@code engine_pack} / {@code mock_instance}，S-306 起包表为 engine_pack），
 * **不建那两个插件的完整 schema**——引用保护只认那两张表里的列，
 * 完整插件行为由各自插件的测试负责（各管各的，不互相代跑）。</p>
 *
 * @author aspinacher
 * @since 2026-11-09
 */
class ArtifactUsageTests {

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore store;
    private static Router router;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("artifact.list")) {
            SqlCatalog.loadText("artifact", Files.readString(
                    Path.of("app/modules/artifact/sql/artifact.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("kernel.config.get")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("artifact-usage-test");
        PlatformConfig platform = new PlatformConfig();
        platform.dialect = "mysql";
        platform.databaseUrl = "jdbc:h2:" + root.resolve("usage.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(platform);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/artifact/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        store = new LocalFileStore(root.resolve("blobs").toString());
        router = new Router();
        new ArtifactHandler().register(router);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from artifact");
        db.execute("delete from sys_config");
        // 引用方的两张表：有的测试造、有的不造（模拟「那个插件没启用」）
        dropIfExists("engine_pack");
        dropIfExists("mock_instance");
    }

    // ── 保护一：被引擎包引用则删不掉 ────────────────────────────────────

    @Test
    void artifactReferencedByEnginePackCannotBeDeleted() {
        long artifactId = uploadArtifact();
        createEnginePackTable();
        db.execute("insert into engine_pack (engine_code, version, filename, artifact_id)"
                + " values ('jmeter', '5.6.3', 'jmeter.zip', ?)", List.of(artifactId));

        int code = deleteCode(artifactId);
        assertEquals(1005, code, "被引擎包引用的制品删不掉（1005 资源冲突）");
        assertNotNull(db.one("select id from artifact where id = ? and is_deleted = 0", List.of(artifactId)),
                "制品仍在（没被软删）");
    }

    // ── 保护二：被挡板实例引用则删不掉 ──────────────────────────────────

    @Test
    void artifactReferencedByMockInstanceCannotBeDeleted() {
        long artifactId = uploadArtifact();
        createMockInstanceTable();
        db.execute("insert into mock_instance (name, deploy_artifact_id, is_deleted)"
                + " values ('挡板A', ?, 0)", List.of(artifactId));

        assertEquals(1005, deleteCode(artifactId), "被挡板实例绑定的制品删不掉");
    }

    /**
     * **软删的挡板实例不算引用**——它已经不用这个包了，拦着不让删是误伤。
     */
    @Test
    void softDeletedMockInstanceDoesNotBlockDeletion() {
        long artifactId = uploadArtifact();
        createMockInstanceTable();
        db.execute("insert into mock_instance (name, deploy_artifact_id, is_deleted)"
                + " values ('挡板A', ?, 1)", List.of(artifactId));

        assertEquals(0, deleteCode(artifactId), "软删的引用不算引用（不误伤）");
    }

    // ── 保护三：引用方插件没启用时不误伤 ────────────────────────────────

    /**
     * **引用方插件没启用 ⇒ 它的表不存在 ⇒ 判「没人引用」，仍可删**。
     *
     * <p>这是「取不到当 0」的理由：那个插件没启用 ⇒ 它的引用方数据也不存在
     * ⇒ 判没人用是<b>对的</b>。若反过来「取不到就拒绝删」，制品库插件一停用
     * 连带别人的引用方插件没装，用户就<b>永远删不掉任何制品</b>。</p>
     */
    @Test
    void artifactIsDeletableWhenReferencingPluginIsAbsent() {
        long artifactId = uploadArtifact();
        // 不建 engine_pack / mock_instance —— 模拟那两个插件没启用
        assertEquals(0, deleteCode(artifactId), "引用方表不存在 ⇒ 仍可删（不误伤）");
        assertNull(db.one("select id from artifact where id = ? and is_deleted = 0", List.of(artifactId)),
                "已软删（查不到未删的行）");
    }

    // ── 保护四：没有引用时照旧能删 ──────────────────────────────────────

    @Test
    void unreferencedArtifactCanStillBeDeleted() {
        long artifactId = uploadArtifact();
        createEnginePackTable();
        createMockInstanceTable();
        // 两个表都在，但都**没引用**这个制品
        assertEquals(0, deleteCode(artifactId), "没人用 ⇒ 照旧能删");
    }

    /** 删除口回的错误码（0 = 成功）。 */
    private static int deleteCode(long artifactId) {
        ScriptContext ctx = ctx();
        ctx.request.method = "DELETE";
        ctx.request.path = "/api/v1/artifacts/" + artifactId;
        Map<String, Object> matched = router.match("DELETE", ctx.request.path);
        assertNotNull(matched, "路由应命中");
        ctx.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        Object raw = ((ApiHandler) matched.get("handler")).handle(ctx);
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    // ── P6：「谁在用」的明细 ──────────────────────────────────────────

    /**
     * **明细要能取回引用方的 id + 名字**（S-234 P6）。
     *
     * <p><b>为什么计数不够</b>：删除被拦时只说「有 3 个挡板实例在用」，
     * 用户还得自己去挡板列表里一个个找 ⇒ 「知道被拦了，但不知道该改哪个」。</p>
     */
    @Test
    void usageDetailsNameTheReferencingRows() {
        long artifactId = uploadArtifact();
        createMockInstanceTable();
        db.execute("insert into mock_instance (name, deploy_artifact_id, is_deleted)"
                + " values ('挡板甲', ?, 0)", List.of(artifactId));
        db.execute("insert into mock_instance (name, deploy_artifact_id, is_deleted)"
                + " values ('挡板乙', ?, 0)", List.of(artifactId));

        List<Map<String, Object>> usages = ArtifactUsage.usages(ctx(), artifactId);
        assertEquals(1, usages.size(), "只有挡板实例引用它（另两个引用方的表不在）");
        Map<String, Object> mock = usages.get(0);
        assertEquals("挡板实例", mock.get("source"), "引用方种类");
        assertEquals(2L, ((Number) mock.get("count")).longValue(), "计数");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) mock.get("items");
        assertNotNull(items, "**明细要带出来**");
        assertEquals(2, items.size(), "两个挡板实例都在明细里");
        List<String> labels = items.stream().map(row -> String.valueOf(row.get("label"))).toList();
        assertTrue(labels.contains("挡板甲") && labels.contains("挡板乙"),
                "明细要能看出**是哪一个**：" + labels);
    }

    /** 传一个删除报错的 message（断言「说清被谁用着」）。 */
    private static String deleteMessage(long artifactId) {
        ScriptContext ctx = ctx();
        ctx.request.method = "DELETE";
        ctx.request.path = "/api/v1/artifacts/" + artifactId;
        Map<String, Object> matched = router.match("DELETE", ctx.request.path);
        ctx.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        Object raw = ((ApiHandler) matched.get("handler")).handle(ctx);
        Object message = ((Map<String, Object>) raw).get("message");
        return message == null ? "" : String.valueOf(message);
    }

    @Test
    void rejectionMessageNamesTheReferencingSource() {
        long artifactId = uploadArtifact();
        createEnginePackTable();
        db.execute("insert into engine_pack (engine_code, version, filename, artifact_id)"
                + " values ('jmeter', '5.6.3', 'jmeter.zip', ?)", List.of(artifactId));

        String message = deleteMessage(artifactId);
        assertTrue(message.contains("压测引擎安装包"),
                "报错要说清被谁用着（用户才知道该去哪儿解除引用）：" + message);
    }

    private static long uploadArtifact() {
        ScriptContext ctx = ctx();
        ctx.request.method = "POST";
        ctx.request.path = "/api/v1/artifacts";
        ctx.request.files.put("file", new MultiPartForm.UploadedFile(
                "file", "disguiser.jar", "jar 字节".getBytes(StandardCharsets.UTF_8)));
        ctx.request.fields.put("category", "MOCK");
        Map<String, Object> matched = router.match("POST", ctx.request.path);
        ctx.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        Object raw = ((ApiHandler) matched.get("handler")).handle(ctx);
        Object id = ((Map<String, Object>) raw).get("data");
        return ((Number) ((Map<String, Object>) id).get("id")).longValue();
    }

    /** 造「引擎包引用」那张表（只造引用保护要认的列）。 */
    private static void createEnginePackTable() {
        // MySQL 口径（H2 MODE=MySQL 同语法）：SQLite 的 integer primary key autoincrement 在 H2 下语法错
        db.execute("create table if not exists engine_pack ("
                + "id bigint not null auto_increment primary key, engine_code text, version text,"
                + " filename text, artifact_id bigint)");
    }

    /** 造「挡板实例引用」那张表（只造引用保护要认的列）。 */
    private static void createMockInstanceTable() {
        // MySQL 口径：同上
        db.execute("create table if not exists mock_instance ("
                + "id bigint not null auto_increment primary key, name text, deploy_artifact_id bigint,"
                + " is_deleted integer not null default 0)");
    }

    private static void dropIfExists(String table) {
        try {
            db.execute("drop table if exists " + table);
        } catch (RuntimeException ignored) {
            // 表本来就不在
        }
    }

    private static ScriptContext ctx() {
        ScriptContext ctx = new ScriptContext(db, store);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", 1L);
        user.put("username", "admin");
        user.put("roles", List.of("ADMIN"));
        user.put("permissions", List.of(ArtifactHandler.MANAGE_PERMISSION));
        ctx.user = user;
        ctx.request = new ServerRequest();
        return ctx;
    }
}
