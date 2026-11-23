package com.bb_docs.hermitix.orbit.artifact;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.FileStore;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.RawBytes;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ArtifactHandler} 未覆盖分支的**第二十三批补测**（coverage-gap 逐行钉）：
 * usages 口（S-318 修复后才能经 {@code Router} 命中）/ 删除拦截的多引用方拼接 /
 * 单包 512MB 上限 / 分类扩展名白名单（含白名单不在、表不在的兜底）/
 * 「存储读回 null」的防御分支 / 分类目录表不在的两处容错。
 *
 * <p>夹具与 {@code ArtifactHandlerTests} 同形：真 H2（MODE=MySQL）+ 真内核 SQL 目录 +
 * 真插件 SQL 目录 + 真 {@link LocalFileStore}，经 {@link Router} 命中后直调处理器；
 * 但**独立建库**（不同 TestTemp 目录）——引用方表（{@code engine_pack} /
 * {@code mock_instance} / {@code ops_resource}）只在用到时现造，用后即弃，互不污染。</p>
 *
 * <p><b>如实留白（修后仍不可达）</b>：{@code checkExtension} 的 {@code category == null}
 * 早退（upload 在它之前已把 null 分类拦下，参数不可达）与 {@code sha256} 的 catch
 * （SHA-256 是 JDK 必备算法）——随 D3 excludes。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class ArtifactHandlerEdgeTests {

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
        Path root = TestTemp.dir("artifact-handler-edge-test");
        PlatformConfig platform = new PlatformConfig();
        platform.dialect = "mysql";
        platform.databaseUrl = "jdbc:h2:" + root.resolve("edge.db").toString()
                .replace(java.io.File.separatorChar, '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from artifact_category");
        db.execute("delete from sys_config");
        dropIfExists("engine_pack");
        dropIfExists("mock_instance");
        dropIfExists("ops_resource");
    }

    // ── usages 口（S-234 P6；S-318 修复后才经 Router 可达） ────────────────

    /** 「谁在用这个制品」：三类引用方一起数，明细一并下发。 */
    @Test
    void usagesEndpointListsEveryReferencingSource() {
        long id = uploadId("disguiser.jar", bytes("jar"), Map.of("category", "MOCK"));
        createEnginePackTable();
        createMockInstanceTable();
        createOpsResourceTable();
        db.execute("insert into engine_pack (engine_code, version, filename, artifact_id)"
                + " values ('jmeter', '5.6.3', 'jmeter.zip', ?)", List.of(id));
        db.execute("insert into mock_instance (name, deploy_artifact_id, is_deleted)"
                + " values ('挡板甲', ?, 0)", List.of(id));
        String spec = String.format("{\"artifactId\": %d}", id);
        db.execute("insert into ops_resource (kind, name, spec) values ('ActionTemplate', '重启服务', ?)",
                List.of(spec));

        List<Map<String, Object>> usages = rows(call("GET", "/api/v1/artifacts/" + id + "/usages", adminCtx()));

        assertEquals(3, usages.size(), "三类引用方全部列出：" + usages);
        assertEquals("压测引擎安装包", usages.get(0).get("source"));
        assertEquals("挡板实例", usages.get(1).get("source"));
        assertEquals("运维动作", usages.get(2).get("source"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) usages.get(1).get("items");
        assertEquals("挡板甲", items.get(0).get("label"), "明细带出「是哪一个」");
    }

    /** 删除被拦时把**多个**引用方一并说清（第二条起走「；」拼接）。 */
    @Test
    void deleteRejectionNamesEverySourceWithSeparator() {
        long id = uploadId("disguiser.jar", bytes("jar"), Map.of("category", "MOCK"));
        createEnginePackTable();
        createMockInstanceTable();
        db.execute("insert into engine_pack (engine_code, version, filename, artifact_id)"
                + " values ('jmeter', '5.6.3', 'jmeter.zip', ?)", List.of(id));
        db.execute("insert into mock_instance (name, deploy_artifact_id, is_deleted)"
                + " values ('挡板甲', ?, 0)", List.of(id));

        Map<String, Object> rejected = env(call("DELETE", "/api/v1/artifacts/" + id, adminCtx()));
        assertEquals(1005, code(rejected));
        String message = String.valueOf(rejected.get("message"));
        assertTrue(message.contains("压测引擎安装包 1 个；挡板实例 1 个"),
                "多个引用方用「；」逐个列出：" + message);
        assertEquals(1, count(), "被拦截时不删行");
    }

    // ── 单包上限（512MB 守卫——此前因「造数组太重」留白） ─────────────────

    /** 超上限 → 1001 且不落库（一条 512MB+1 的数组，一次性分配，测完即可回收）。 */
    @Test
    void uploadRejectsOversizedContent() {
        byte[] oversized = new byte[512 * 1024 * 1024 + 1];

        Map<String, Object> rejected = env(upload("huge.bin", oversized, Map.of("category", "MOCK")));

        assertEquals(1001, code(rejected));
        assertTrue(String.valueOf(rejected.get("message")).contains("文件过大"),
                "要说明是超上限：" + rejected.get("message"));
        assertEquals(0, count(), "拒收不落库");
    }

    // ── 分类扩展名白名单（S-224） ───────────────────────────────────────

    /** 白名单不在（扩展名不符）→ 1001，错误里带白名单与当前文件名。 */
    @Test
    void uploadRejectsDisallowedExtension() {
        categoryWithExtensions("ENGINE", ".zip,.tar.gz");

        Map<String, Object> rejected = env(upload("evil.jar", bytes("x"), Map.of("category", "ENGINE")));

        assertEquals(1001, code(rejected));
        String message = String.valueOf(rejected.get("message"));
        assertTrue(message.contains("只接受这些扩展名") && message.contains(".zip,.tar.gz")
                        && message.contains("evil.jar"),
                "错误要说清白名单与当前文件名：" + message);
        assertEquals(0, count(), "拒收不落库");
    }

    /** 白名单项**不带点**、混**空项**也照常匹配（trim / 补点 / 跳空 三条内部分支一次走全）。 */
    @Test
    void uploadAcceptsExtensionWithoutLeadingDotAndSkipsBlankItems() {
        // 空项要放在**匹配项之前**——循环首个命中即返回，排在其后的空项永远走不到「跳过」分支
        categoryWithExtensions("ENGINE", ", ,zip");

        Map<String, Object> ok = data(upload("engine.zip", bytes("x"), Map.of("category", "ENGINE")));

        assertNotNull(ok.get("id"), "不带点也匹配（自动补点）：" + ok);
        assertEquals(1, count());
    }

    /** 目录表整个不在（老库）→ 白名单校验跳过、上传照常成功（容错分支）。 */
    @Test
    void uploadSkipsExtensionCheckWhenCategoryTableMissing() {
        try {
            db.execute("drop table artifact_category");

            Map<String, Object> ok = data(upload("anything.bin", bytes("x"),
                    Map.of("category", "WHATEVER")));

            assertNotNull(ok.get("id"), "表不在 → 不校验、照常收：" + ok);
            assertEquals(1, count());
        } finally {
            // V1 全是 create table if not exists——重放即可把表带回来
            database.runScript(readFile("app/modules/artifact/db/migration/V1__init.sql"));
        }
    }

    /** 目录表整个不在 → 分类清单**空表不炸**（容错分支，S-275 空目录语义的容错面）。 */
    @Test
    void categoriesFallBackToEmptyListWhenTableMissing() {
        try {
            db.execute("drop table artifact_category");

            List<Map<String, Object>> codes = dataList(
                    call("GET", "/api/v1/artifacts/categories", adminCtx()));

            assertTrue(codes.isEmpty(), "表不在 → 空清单（不炸、不回落到写死的清单）");
        } finally {
            database.runScript(readFile("app/modules/artifact/db/migration/V1__init.sql"));
        }
    }

    // ── 「取不到字节」的防御分支 ────────────────────────────────────────

    /**
     * 存储后端**返回 null**（违背「不存在即抛」契约的包装实现）→ 仍回 1004 而非 NPE。
     * 正经后端不会这样（LocalFileStore/S3FileStore 不存在即抛），但处理器不该把
     * 一个违约实现放大成 500——防御分支按「契约被违约」的形态钉住。
     */
    @Test
    void downloadReportsMissingContentWhenStoreReturnsNull() {
        long id = uploadId("ghost.bin", bytes("x"), Map.of("category", "MOCK"));
        db.execute("update artifact set store_key = 'null-return-key' where id = ?", List.of(id));

        ScriptContext ctx = new ScriptContext(db, new FileStore() {
            @Override
            public String save(String namespace, String filename, byte[] content) {
                return store.save(namespace, filename, content);
            }

            @Override
            public byte[] read(String key) {
                return null;   // 违约实现：不存在也不抛
            }

            @Override
            public void delete(String key) {
                store.delete(key);
            }

            @Override
            public String backend() {
                return store.backend();
            }
        });
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", 1L);
        user.put("username", "admin");
        user.put("roles", List.of("ADMIN"));
        user.put("permissions", List.of());
        ctx.user = user;
        ctx.request = new ServerRequest();

        Map<String, Object> rejected = env(call("GET", "/api/v1/artifacts/" + id + "/download", ctx));
        assertEquals(1004, code(rejected), "null 字节也是「内容缺失」→ 1004，不是 NPE");
        assertTrue(String.valueOf(rejected.get("message")).contains("内容缺失"),
                "给一句线索：" + rejected.get("message"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void categoryWithExtensions(String code, String extensions) {
        db.execute("insert into artifact_category (code, name, builtin, sort_order, is_deleted, extensions)"
                + " values (?, ?, 0, 0, 0, ?)", List.of(code, code, extensions));
    }

    private static void createEnginePackTable() {
        db.execute("create table if not exists engine_pack ("
                + "id bigint not null auto_increment primary key, engine_code text, version text,"
                + " filename text, artifact_id bigint)");
    }

    private static void createMockInstanceTable() {
        db.execute("create table if not exists mock_instance ("
                + "id bigint not null auto_increment primary key, name text,"
                + " deploy_artifact_id bigint, is_deleted integer not null default 0)");
    }

    private static void createOpsResourceTable() {
        db.execute("create table if not exists ops_resource ("
                + "id bigint not null auto_increment primary key, kind text, name text, spec text)");
    }

    private static void dropIfExists(String table) {
        try {
            db.execute("drop table if exists " + table);
        } catch (RuntimeException ignored) {
            // 表本来就不在
        }
    }

    /** 上传并取回新行 id（夹具里的返回值是信封，拆一层）。 */
    private static long uploadId(String filename, byte[] content, Map<String, String> fields) {
        return ((Number) data(upload(filename, content, fields)).get("id")).longValue();
    }

    private static Object upload(String filename, byte[] content, Map<String, String> fields) {
        ScriptContext ctx = adminCtx();
        ctx.request.files.put("file", new MultiPartForm.UploadedFile("file", filename, content));
        ctx.request.fields.putAll(fields);
        return call("POST", "/api/v1/artifacts", ctx);
    }

    @SuppressWarnings("unchecked")
    private static Object call(String method, String path, ScriptContext ctx) {
        ctx.request.method = method;
        ctx.request.path = path;
        Map<String, Object> matched = router.match(method, path);
        assertNotNull(matched, "路由应命中：" + method + " " + path);
        ctx.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        return ((ApiHandler) matched.get("handler")).handle(ctx);
    }

    private static ScriptContext adminCtx() {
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

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String readFile(String path) {
        try {
            return Files.readString(Path.of(path), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("读不到夹具文件：" + path, ex);
        }
    }

    private int count() {
        return ((Number) db.one("select count(*) as c from artifact").get("c")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) ((Map<String, Object>) raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> dataList(Object raw) {
        return (List<Map<String, Object>>) ((Map<String, Object>) raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static int code(Object raw) {
        if (raw instanceof RawBytes) {
            return ((RawBytes) raw).status();
        }
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
