package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SysUploadStore;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.RawBytes;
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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 编辑器上传 {@link UploadRoutes}：真 SQLite（内核 schema）+ 真 SQL 目录 + 真 {@link LocalFileStore}，
 * 经 {@link Router} 命中路由后直调 handler。
 *
 * <p>钉四件事：上传要带 `file`（缺 / 空 / 超限都 1001）；`token` 是**不可猜的长随机串**、真实存储键**不下发**
 * （只存库）；`filename` 只留基名（防目录穿越）、`contentType` 按扩展名猜；匿名下载按 token 取字节**原样**回，
 * 取不到 / 文件不可读都 1004。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class UploadRoutesTests {

    private static final long MAX_BYTES = 20L * 1024 * 1024;
    private static Database database;
    private static DataAccess db;
    private static SysUploadStore uploads;
    private static LocalFileStore store;
    private static Router router;

    @BeforeAll
    static void openDatabase() throws Exception {
        // 同 JVM 内只载一次内核目录（守卫键取常驻的 kernel.config.all；kernel.upload.* 已收编 mapper）
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("upload-routes-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("kernel.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        store = new LocalFileStore(root.resolve("files").toString());
        uploads = new SysUploadStore(database);
        router = new Router();
        new UploadRoutes(uploads).register(router);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from sys_upload");
    }

    @Test
    void safeNameStripsPathAndControlChars() {
        assertEquals("file", UploadRoutes.safeName(null));
        assertEquals("file", UploadRoutes.safeName("   "));
        assertEquals("c.png", UploadRoutes.safeName("a/b/c.png"), "只留基名");
        assertEquals("file.txt", UploadRoutes.safeName("dir\\file.txt"), "反斜杠也是分隔符");
        assertEquals("passwd", UploadRoutes.safeName("../../etc/passwd"), "目录穿越被削平");
        assertEquals("abc", UploadRoutes.safeName("ab" + (char) 7 + "c"), "控制字符去掉");

        String longName = "x".repeat(200) + ".png";
        String kept = UploadRoutes.safeName(longName);
        assertEquals(180, kept.length(), "超长只留尾部 180");
        assertTrue(longName.endsWith(kept));
    }

    @Test
    void contentTypeGuessesByExtension() {
        assertEquals("image/png", UploadRoutes.contentTypeOf("a.png"));
        assertEquals("image/jpeg", UploadRoutes.contentTypeOf("a.JPG"), "扩展名大小写不敏感");
        assertEquals("image/jpeg", UploadRoutes.contentTypeOf("a.jpeg"));
        assertEquals("image/gif", UploadRoutes.contentTypeOf("a.gif"));
        assertEquals("image/webp", UploadRoutes.contentTypeOf("a.webp"));
        assertEquals("image/bmp", UploadRoutes.contentTypeOf("a.bmp"));
        assertEquals("image/svg+xml", UploadRoutes.contentTypeOf("a.svg"));
        assertEquals("image/x-icon", UploadRoutes.contentTypeOf("a.ico"));
        assertEquals("application/pdf", UploadRoutes.contentTypeOf("a.pdf"));
        assertEquals("text/plain; charset=utf-8", UploadRoutes.contentTypeOf("a.txt"));
        assertEquals("text/plain; charset=utf-8", UploadRoutes.contentTypeOf("a.log"));
        assertEquals("text/markdown; charset=utf-8", UploadRoutes.contentTypeOf("a.md"));
        assertEquals("text/csv; charset=utf-8", UploadRoutes.contentTypeOf("a.csv"));
        assertEquals("application/json; charset=utf-8", UploadRoutes.contentTypeOf("a.json"));
        assertEquals("application/xml; charset=utf-8", UploadRoutes.contentTypeOf("a.xml"));
        assertEquals("application/zip", UploadRoutes.contentTypeOf("a.zip"));
        assertEquals("application/gzip", UploadRoutes.contentTypeOf("a.gz"));
        assertEquals("application/msword", UploadRoutes.contentTypeOf("a.doc"));
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                UploadRoutes.contentTypeOf("a.docx"));
        assertEquals("application/vnd.ms-excel", UploadRoutes.contentTypeOf("a.xls"));
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                UploadRoutes.contentTypeOf("a.xlsx"));
        assertEquals("application/vnd.ms-powerpoint", UploadRoutes.contentTypeOf("a.ppt"));
        assertEquals("application/vnd.openxmlformats-officedocument.presentationml.presentation",
                UploadRoutes.contentTypeOf("a.pptx"));

        assertEquals("application/octet-stream", UploadRoutes.contentTypeOf("a.bin"), "未知扩展名");
        assertEquals("application/octet-stream", UploadRoutes.contentTypeOf("Makefile"), "无扩展名");
        assertEquals("application/octet-stream", UploadRoutes.contentTypeOf(null));
    }

    @Test
    void uploadValidatesFile() {
        assertEquals(1001, code(upload(null, null)), "缺 file 字段");
        assertEquals(1001, code(upload("empty.png", new byte[0])), "空内容");
        assertEquals(1001, code(upload("big.bin", new byte[(int) MAX_BYTES + 1])), "超限");
        assertEquals(0, count("select count(*) as c from sys_upload"), "校验失败不落库");
    }

    @Test
    void uploadStoresTokenRowAndFileUnderShard() {
        byte[] content = "hello".getBytes(StandardCharsets.UTF_8);
        Map<String, Object> r = data(upload("../../插图.PNG", content));
        String token = String.valueOf(r.get("token"));
        assertTrue(token.matches("[0-9a-f]{32}"), "32 位十六进制随机 token");
        assertEquals("/api/v1/public/files/" + token, r.get("url"));
        assertEquals("插图.PNG", r.get("filename"), "名字只留基名");
        assertEquals("image/png", r.get("contentType"));
        assertEquals(content.length, ((Number) r.get("size")).intValue());

        Map<String, Object> row = db.one(
                "select stored_key as \"storedKey\", filename, content_type as ct, size, creator from sys_upload"
                        + " where token = ?", List.of(token));
        assertNotNull(row, "落了一行 sys_upload");
        String storedKey = String.valueOf(row.get("storedKey"));
        assertTrue(storedKey.startsWith("uploads/" + token.substring(0, 2) + "/"), "存储键按 token 前两位分片");
        assertEquals("alice", row.get("creator"));
        assertArrayEquals(content, store.read(storedKey), "字节真的落盘");
        assertTrue(!String.valueOf(r.get("url")).contains(storedKey), "真实存储键不下发");
    }

    @Test
    void serveReturnsBytesByTokenAndErrorsOnMissing() {
        byte[] content = "图片字节".getBytes(StandardCharsets.UTF_8);
        String token = String.valueOf(data(upload("pic.png", content)).get("token"));

        RawBytes served = (RawBytes) serve(token);
        assertEquals(200, served.status());
        assertEquals("image/png", served.contentType());
        assertArrayEquals(content, served.body());

        assertEquals(1004, code(serve("deadbeef")), "无此行 → 1004");

        // 库里有行但盘上没文件 → 不可读也 1004
        uploads.insert("cafe", "uploads/zz/missing.bin", "missing.bin",
                "application/octet-stream", 3L, "alice", "2026-01-01 00:00:00");
        assertEquals(1004, code(serve("cafe")), "文件不可读 → 1004");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object upload(String filename, byte[] content) {
        ScriptContext ctx = ctx("POST", "/api/v1/me/uploads");
        if (filename != null || content != null) {
            ctx.request.files.put("file", new MultiPartForm.UploadedFile("file", filename, content));
        }
        return invoke("POST", "/api/v1/me/uploads", ctx);
    }

    private static Object serve(String token) {
        ScriptContext ctx = ctx("GET", "/api/v1/public/files/" + token);
        ctx.request.pathVars.put("token", token);
        return invoke("GET", "/api/v1/public/files/" + token, ctx);
    }

    @SuppressWarnings("unchecked")
    private static Object invoke(String method, String actualPath, ScriptContext ctx) {
        Map<String, Object> matched = router.match(method, actualPath);
        assertNotNull(matched, "路由应命中：" + method + " " + actualPath);
        ctx.request.pathVars = (Map<String, String>) matched.get("pathVars");
        return ((ApiHandler) matched.get("handler")).handle(ctx);
    }

    private static ScriptContext ctx(String method, String path) {
        ScriptContext ctx = new ScriptContext(db, store);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        request.pathVars = new LinkedHashMap<>();
        request.params = new LinkedHashMap<>();
        request.body = new LinkedHashMap<>();
        ctx.request = request;
        return ctx;
    }

    private static int count(String sql) {
        return ((Number) db.one(sql).get("c")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        if (raw instanceof RawBytes) {
            return ((RawBytes) raw).status();
        }
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
