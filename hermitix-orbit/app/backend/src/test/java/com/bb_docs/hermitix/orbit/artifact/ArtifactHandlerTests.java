package com.bb_docs.hermitix.orbit.artifact;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 制品库插件 {@link ArtifactHandler}（原内核 {@code ArtifactRoutes}，2026-11-06 退出内核）**处理器层**：
 * 真 SQLite（插件表 {@code artifact}）+ 真 SQL 目录 + 真 {@link LocalFileStore}，经 {@link Router}
 * 命中路由后直调。
 *
 * <p>本类原名 {@code ArtifactRoutesTests}（S-166 首版直调处理器、绕过路由，遗留 17/106 行）；
 * 2026-11-06 随制品搬插件改为经 {@code Router} 命中，并保留首版的两条语义——
 * **字节只记一行**、**软删保留行但令牌失效**。</p>
 *
 * <p>钉四件事：① 上传**限管理员**（1003）且校验内容（空 → 1001，拒收不落库）；② **同名同版本冲突**
 * → 1005（不悄悄堆两份）；③ 分类是**数据不是枚举**——合法性由分类目录表裁定（S-275 起无内置预置），
 * 认不出 → 明确报错（S-224）、空 → 要求指定（S-275 后无 OTHER 兜底）；④ 下载：登录态按 id、匿名按令牌，
 * 行不在 1004、**字节取不到也 1004**（「已丢失」不是「服务坏了」，同 `UploadRoutes`，见 S-208）。</p>
 *
 * <p><b>读内核的 `sys_config`，但不长内核里**：制品不住内核（「零插件时还做得成吗」——做得成），
 * 可它要用的那张「平台基础配置」表本来就在内核。这正是外置配置的用法。</p>
 *
 * <p><b>未覆盖的三处（如实留白）**：超 512MB → 1001 那条要造 512MB+ 数组，太重，且与「空内容」同码
 * 1001、契约已覆盖；`bytes == null → 1004` 与 `sha256` 的 catch 都是**不可达防御尾巴**（两后端 `read`
 * 契约是「不存在**抛**」、JDK 一定有 SHA-256），随 D3 excludes。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ArtifactHandlerTests {

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore store;
    private static SystemConfigStore config;
    private static Router router;

    @BeforeAll
    static void openDatabase() throws Exception {
        // 插件自己的 SQL 目录（`artifact.*`）
        if (!SqlCatalog.keys().contains("artifact.list")) {
            SqlCatalog.loadText("artifact", Files.readString(
                    Path.of("app/plugins/artifact/sql/artifact.sql"), StandardCharsets.UTF_8));
        }
        // 内核目录：只为了 `sys_config` 那行配置（分类清单）——不是制品本身
        if (!SqlCatalog.keys().contains("kernel.config.get")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("artifact-handler-test");
        PlatformConfig platform = new PlatformConfig();
        platform.dialect = "mysql";
        platform.databaseUrl = "jdbc:h2:" + root.resolve("artifacts.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(platform);
        db = new DataAccess(database);
        // 内核建表（sys_config）+ 插件建表（artifact）
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/artifact/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        store = new LocalFileStore(root.resolve("blobs").toString());
        config = new SystemConfigStore(database);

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
    }

    // ── 分类清单（前端下拉的唯一真源）────────────────────────────────

    /** S-275：清单=分类目录表；**表空 → 空清单**，没有任何写死的兜底。 */
    @Test
    void categoriesEndpointReturnsTableRowsOnly() {
        assertTrue(dataList(call("GET", "/api/v1/artifacts/categories", ctx(true))).isEmpty(),
                "表空 → 空清单（无内置预置、无兜底）");
        db.execute("insert into artifact_category (code, name, builtin, sort_order, is_deleted)"
                + " values ('ENGINE', '压测引擎', 0, 0, 0)");
        assertEquals(List.of("ENGINE"), dataList(call("GET", "/api/v1/artifacts/categories", ctx(true))),
                "建了分类就返回它（用户自建即生效）");
    }

    @Test
    void categoriesEndpointNeedsNoAdminButIsNotPublic() {
        // 非管理员也能读（前端要显示下拉）——不要求管理员
        assertNotNull(dataList(call("GET", "/api/v1/artifacts/categories", ctx(false))),
                "非管理员也要能读分类清单（否则前端下拉空了）");
    }

    @Test
    void uploadAcceptsAnyCategoryWhenTableEmpty() {
        // S-275：目录空（老库无目录）→ 保持既有兼容语义「不限」；大小写归一仍发生
        Map<String, Object> result = data(upload("jdk.tar.gz", bytes("x"),
                Map.of("category", "jdk", "name", "JDK17")));
        assertEquals("JDK", result.get("category"), "目录空 → 任意分类可传（归一为大写）");
    }

    // ── 上传 ────────────────────────────────────────────────────────────

    @Test
    void uploadRejectsMissingFileField() {
        assertEquals(1001, code(call("POST", "/api/v1/artifacts", ctx(true))), "缺 file 字段 → 1001");
        assertEquals(0, count());
    }

    @Test
    void uploadRejectsEmptyContentWithoutWriting() {
        assertEquals(1001, code(upload("empty.jar", new byte[0], Map.of())), "空内容 → 1001");
        assertEquals(0, count(), "校验失败不落库");
    }

    @Test
    void uploadRequiresManagePermission() {
        int thrown = assertThrows(com.bb_docs.hermitix.orbit.common.ApiException.class,
                () -> upload("a.jar", bytes("x"), Map.of(), false)).getCode();
        assertEquals(1003, thrown, "无 manage 权限点 → 1003");
        assertEquals(0, count());
    }

    /**
     * **有 manage 权限点的非管理员也能上传**（S-231）。
     *
     * <p>此前上传门是 {@code requireAdmin()}——**只允许平台管理员**，
     * 而制品的日常使用者是运维人员（他们要传挡板包）。现改为权限点判定，
     * 运维角色经角色模板拿到 {@code artifact:manage:platform} 即可上传。</p>
     */
    @Test
    void uploadAllowedForNonAdminWithManagePermission() {
        Map<String, Object> result = data(upload("a.jar", bytes("x"), Map.of("category", "MOCK"), false, true));
        assertNotNull(result.get("id"), "有 manage 权限点即可上传");
        assertEquals(1, count());
    }

    /**
     * 删除：软删保留行、**令牌随之失效**（S-231 新增的路由）。
     *
     * <p>此前页面上有「删除」按钮、后端**没有这条路由** ⇒ 点了必然 404。</p>
     */
    @Test
    void deleteRemovesFromListAndInvalidatesToken() {
        Map<String, Object> created = data(upload("x.jar", bytes("x"), Map.of("category", "MOCK")));
        long id = ((Number) created.get("id")).longValue();
        String token = String.valueOf(created.get("downloadToken"));

        Map<String, Object> deleted = data(call("DELETE", "/api/v1/artifacts/" + id, adminCtx(Map.of())));
        assertEquals(true, deleted.get("deleted"));

        assertEquals(1, count(), "软删保留行（全表计数含软删行）");
        assertEquals(0, rows(call("GET", "/api/v1/artifacts", adminCtx(Map.of()))).size(),
                "列表里没有了");
        assertNotNull(db.one("select id from artifact where id = ?", List.of(id)),
                "软删保留行——历史可追");
        assertEquals(1004, code(serve(token)), "令牌随之失效");
        assertEquals(1004, code(call("GET", "/api/v1/artifacts/" + id + "/download", adminCtx(Map.of()))),
                "登录态按 id 也取不到");
    }

    @Test
    void deleteRejectsMissingArtifact() {
        assertEquals(1004, code(call("DELETE", "/api/v1/artifacts/999999", adminCtx(Map.of()))));
    }

    @Test
    void deleteRequiresManagePermission() {
        Map<String, Object> created = data(upload("x.jar", bytes("x"), Map.of("category", "MOCK")));
        long id = ((Number) created.get("id")).longValue();
        assertThrows(com.bb_docs.hermitix.orbit.common.ApiException.class,
                () -> call("DELETE", "/api/v1/artifacts/" + id, ctx(false)));
        assertEquals(1, count(), "无权限时不得删");
    }

    @Test
    void uploadStoresRowBytesAndAnonymousToken() {
        byte[] content = bytes("jar 字节");
        Map<String, String> fields = Map.of("category", "engine", "name", "JMeter", "version", "5.6.3",
                "description", "压测引擎");
        Map<String, Object> result = data(upload("apache-jmeter-5.6.3.zip", content, fields));

        String token = String.valueOf(result.get("downloadToken"));
        assertTrue(token.matches("[0-9a-f]{32}"), "32 位十六进制令牌：" + token);
        assertEquals("/api/v1/public/artifacts/" + token, result.get("downloadUrl"),
                "下发给目标机的地址（与 ops 匿名口共用，令牌即授权）");
        assertEquals("ENGINE", result.get("category"), "分类归一为大写");
        assertEquals("JMeter", result.get("name"));
        assertEquals("5.6.3", result.get("version"));
        assertEquals(content.length, ((Number) result.get("sizeBytes")).intValue());
        assertEquals(64, String.valueOf(result.get("sha256")).length(), "sha256 应算出 64 位十六进制");

        Map<String, Object> row = db.one("select store_key as \"storeKey\", uploader, mime from artifact"
                + " where id = ?", List.of(((Number) result.get("id")).longValue()));
        assertArrayEquals(content, store.read(String.valueOf(row.get("storeKey"))), "字节真的落盘");
        assertEquals("admin", row.get("uploader"), "记上传者");
        assertEquals("application/zip", row.get("mime"), "按扩展名猜 MIME");
        assertEquals(1, count(), "字节只记一行——不再另存第二份台账");
    }

    /** S-275：无 OTHER 兜底——空分类明确报错；名字回落文件名是另一件事，单测。 */
    @Test
    void uploadRejectsEmptyCategory() {
        assertEquals(1001, code(upload("engine.jar", bytes("x"), Map.of("name", "JMeter"))),
                "空分类 → 1001 请指定分类（不再静默归 OTHER）");
        assertEquals(0, count(), "校验失败不落库");
        Map<String, Object> result = data(upload("engine.jar", bytes("x"),
                Map.of("category", "ENGINE", "name", "   ")));
        assertEquals("engine.jar", result.get("name"), "名字空白 → 回落文件名");
        assertNull(result.get("version"), "不传版本即 null");
    }

    @Test
    void uploadRejectsDuplicateCategoryNameVersion() {
        Map<String, String> fields = Map.of("category", "ENGINE", "name", "JMeter", "version", "5.6.3");
        assertEquals(0, code(upload("a.zip", bytes("one"), fields)));
        assertEquals(1005, code(upload("b.zip", bytes("two"), fields)), "同名同版本 → 1005");
        assertEquals(1, count(), "冲突不落第二份");
    }

    // ── 分类由数据裁定 ──────────────────────────────────────────────────

    /**
     * 分类清单由**分类目录表**裁定（S-224 起真源是表；S-275 起无配置键/内置预置）。
     *
     * <p><b>⚠️ S-224 改了「清单外的分类」的处理</b>：此前被**静默归到 OTHER**——
     * 用户以为自己放进了「挡板包」，实际落在「其它」里，界面上看不出来。
     * 现在**明确报错**（1001）。</p>
     */
    @Test
    void categoriesComeFromTableAndUnknownIsRejected() {
        for (String code : java.util.List.of("ENGINE", "MOCK", "CUSTOM")) {
            db.execute("insert into artifact_category (code, name, builtin, sort_order, is_deleted)"
                    + " values (?, ?, 0, 0, 0)", java.util.List.of(code, code));
        }

        assertEquals("CUSTOM", data(upload("k6", bytes("x"), Map.of("category", "custom"))).get("category"),
                "目录里声明过的分类被接受（大小写归一）");
        assertEquals("MOCK", data(upload("m.bin", bytes("y"), Map.of("category", "MOCK"))).get("category"));
        assertEquals(1001, code(upload("z.bin", bytes("z"), Map.of("category", "GATLING"))),
                "清单外的分类 → 明确报错（不再静默归 OTHER：用户看不出来自己放错地方了）");
    }

    // ── 列表 ────────────────────────────────────────────────────────────

    @Test
    void listFiltersByCategoryAndHidesInternals() {
        upload("a.zip", bytes("a"), Map.of("category", "ENGINE", "name", "A"));
        upload("b.zip", bytes("b"), Map.of("category", "MOCK", "name", "B"));

        List<Map<String, Object>> all = rows(call("GET", "/api/v1/artifacts", adminCtx(Map.of())));
        assertEquals(2, all.size(), "不传 category → 全部");
        assertFalse(all.get(0).containsKey("storeKey"), "存储键是内部信息，不下发");
        assertFalse(all.get(0).containsKey("downloadToken"), "令牌也不在列表里");

        List<Map<String, Object>> mock = rows(call("GET", "/api/v1/artifacts",
                adminCtx(Map.of("category", "mock"))));
        assertEquals(1, mock.size(), "按分类过滤（大小写不敏感）");
        assertEquals("B", mock.get(0).get("name"));
    }

    // ── 下载 ────────────────────────────────────────────────────────────

    @Test
    void downloadByIdReturnsRawBytes() {
        byte[] content = bytes("artifact 字节");
        long id = ((Number) data(upload("jdk.tar.gz", content, Map.of("name", "JDK", "category", "ENGINE"))).get("id")).longValue();

        RawBytes served = (RawBytes) call("GET", "/api/v1/artifacts/" + id + "/download", adminCtx(Map.of()));
        assertEquals(200, served.status());
        assertEquals("application/gzip", served.contentType(), "按扩展名猜（.tar.gz → gzip）");
        assertArrayEquals(content, served.body());
    }

    @Test
    void downloadByIdRejectsMissing() {
        assertEquals(1004, code(call("GET", "/api/v1/artifacts/999999/download", adminCtx(Map.of()))));
    }

    @Test
    void anonymousDownloadValidatesToken() {
        byte[] content = bytes("匿名下载字节");
        String token = String.valueOf(data(upload("m.jar", content, Map.of("category", "MOCK"))).get("downloadToken"));

        assertEquals(1001, code(serve("nothex")), "令牌形状不对 → 1001");
        assertEquals(1001, code(serve(null)), "缺令牌 → 1001");
        assertEquals(1004, code(serve("0".repeat(32))), "形状对但查不到 → 1004");

        RawBytes served = (RawBytes) serve(token);
        assertEquals(200, served.status());
        assertArrayEquals(content, served.body());
    }

    @Test
    void unreadableBlobReportsNotFoundNotServerError() {
        long id = ((Number) data(upload("gone.bin", bytes("x"), Map.of("category", "OTHER"))).get("id")).longValue();
        db.execute("update artifact set store_key = 'artifacts/other/nope' where id = ?", List.of(id));

        Map<String, Object> env = (Map<String, Object>) call("GET", "/api/v1/artifacts/" + id + "/download",
                adminCtx(Map.of()));
        assertEquals(1004, code(env), "行在、盘上没文件 → 1004（S-208：不是 1006，同 UploadRoutes）");
        assertTrue(String.valueOf(env.get("message")).contains("不可读"), "给一句线索：" + env);
    }

    @Test
    void softDeleteKeepsRowButKillsToken() {
        Map<String, Object> created = data(upload("k6.zip", bytes("k6"), Map.of("name", "k6", "category", "ENGINE")));
        long id = ((Number) created.get("id")).longValue();
        String token = String.valueOf(created.get("downloadToken"));

        db.execute("update artifact set is_deleted = 1 where id = ?", List.of(id));

        assertNotNull(db.one("select id from artifact where id = ?", List.of(id)),
                "软删保留行——历史可追");
        assertEquals(1004, code(serve(token)), "删除后匿名令牌立即失效");
        assertEquals(1004, code(call("GET", "/api/v1/artifacts/" + id + "/download", adminCtx(Map.of()))),
                "登录态按 id 也取不到");
    }

    // ── MIME 推断（静态，下载类型靠它） ─────────────────────────────────

    @Test
    void mimeOfGuessesGzipAndBinaryFallback() {
        assertEquals("application/gzip", ArtifactHandler.mimeOf("x.tar.gz"));
        assertEquals("application/gzip", ArtifactHandler.mimeOf("x.tgz"));
        assertEquals("application/gzip", ArtifactHandler.mimeOf("x.gz"));
        assertEquals("application/zip", ArtifactHandler.mimeOf("x.ZIP"), "扩展名大小写不敏感");
        assertEquals("application/java-archive", ArtifactHandler.mimeOf("x.jar"));
        assertEquals("application/octet-stream", ArtifactHandler.mimeOf("x.unknown"), "认不出 → 二进制流");
        assertEquals("application/octet-stream", ArtifactHandler.mimeOf(null));
    }

    /**
     * **文本类型要认**（S-226 随运维制品合并补齐）。
     *
     * <p>旧 ops 壳认 {@code .txt / .log / .md}，合并到制品库后**不能把能力弄丢**——
     * 否则浏览器拿到「二进制流」，文本制品只能当文件下载、预览也认不出类型。</p>
     */
    @Test
    void mimeOfRecognizesTextAndScriptTypes() {
        assertEquals("text/plain", ArtifactHandler.mimeOf("note.txt"));
        assertEquals("text/plain", ArtifactHandler.mimeOf("run.log"));
        assertEquals("text/plain", ArtifactHandler.mimeOf("README.md"));
        assertEquals("application/json", ArtifactHandler.mimeOf("data.json"));
        assertEquals("text/csv", ArtifactHandler.mimeOf("rows.csv"));
        assertEquals("application/xml", ArtifactHandler.mimeOf("pom.xml"));
        assertEquals("text/html", ArtifactHandler.mimeOf("index.html"));
        assertEquals("application/yaml", ArtifactHandler.mimeOf("conf.yaml"));
        assertEquals("application/x-sh", ArtifactHandler.mimeOf("run.sh"));
        assertEquals("text/x-python", ArtifactHandler.mimeOf("run.py"));
        assertEquals("text/x-groovy", ArtifactHandler.mimeOf("run.groovy"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object upload(String filename, byte[] content, Map<String, String> fields) {
        return upload(filename, content, fields, true);
    }

    private static Object upload(String filename, byte[] content, Map<String, String> fields, boolean admin) {
        return upload(filename, content, fields, admin, false);
    }

    /**
     * 上传夹具。
     *
     * @param admin 是否平台管理员（ADMIN 天然拥有全部权限点）
     * @param manage 是否带 {@code artifact:manage:platform} 权限点（非管理员的运维角色靠它拿写权限）
     */
    private static Object upload(String filename, byte[] content, Map<String, String> fields,
                                 boolean admin, boolean manage) {
        ScriptContext ctx = ctx(admin, manage);
        ctx.request.files.put("file", new MultiPartForm.UploadedFile("file", filename, content));
        ctx.request.fields.putAll(fields);
        return call("POST", "/api/v1/artifacts", ctx);
    }

    private static Object serve(String token) {
        return call("GET", "/api/v1/public/library/" + token, adminCtx(Map.of()));
    }

    @SuppressWarnings("unchecked")
    private static Object call(String method, String path, ScriptContext ctx) {
        ctx.request.method = method;
        // **必须填 path**：处理器按 path 分派（`/download` 与 `/public/library/` 两个分支）。
        // 内核版是四条路由各挂一个方法，不填也能跑；收到一个处理器里就得填。
        ctx.request.path = path;
        Map<String, Object> matched = router.match(method, path);
        assertNotNull(matched, "路由应命中：" + method + " " + path);
        ctx.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        return ((ApiHandler) matched.get("handler")).handle(ctx);
    }

    private static ScriptContext adminCtx(Map<String, String> params) {
        ScriptContext ctx = ctx(true);
        ctx.request.params.putAll(params);
        return ctx;
    }

    private static ScriptContext ctx(boolean admin) {
        return ctx(admin, false);
    }

    /**
     * 造一个调用上下文。
     *
     * @param admin 是否平台管理员（ADMIN 天然拥有全部权限点）
     * @param manage 是否带 {@code artifact:manage:platform} 权限点
     */
    private static ScriptContext ctx(boolean admin, boolean manage) {
        ScriptContext ctx = new ScriptContext(db, store);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", 1L);
        user.put("username", "admin");
        user.put("roles", admin ? List.of("ADMIN") : List.of("USER"));
        user.put("permissions", manage
                ? List.of(ArtifactHandler.MANAGE_PERMISSION)
                : List.of());
        ctx.user = user;
        ctx.request = new ServerRequest();
        return ctx;
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private int count() {
        return ((Number) db.one("select count(*) as c from artifact").get("c")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    /** 信封里的 `data` 是**数组**时的取法（本类里只有分类清单口是这种形状）。 */
    @SuppressWarnings("unchecked")
    private static List<Object> dataList(Object raw) {
        return (List<Object>) ((Map<String, Object>) raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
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
