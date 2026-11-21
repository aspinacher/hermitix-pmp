package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.FileStore;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.RawBytes;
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

/**
 * 制品匿名下载口（{@link ArtifactPublicDownload}）：真 SQLite（插件表 `artifact`）+ 真本地 FileStore。
 *
 * <p>钉「令牌即授权」的边界：令牌**形状非法**（非 32 位小写十六进制）1001、认不到 / 已软删 1004、
 * 存储字节缺失或不可读**不得**静默返回空（1006 / 1004）；命中则**原始字节**直出（`RawBytes`，不套 JSON 信封）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ArtifactPublicDownloadTests {

    private static final String TOKEN = "0123456789abcdef0123456789abcdef";

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;
    private static Path storeRoot;

    @BeforeAll
    static void openDatabase() throws Exception {
        // 制品表的 SQL 目录在**制品库插件**里（2026-11-06 退出内核）
        if (!SqlCatalog.keys().contains("artifact.byToken")) {
            SqlCatalog.loadText("artifact", Files.readString(
                    Path.of("app/modules/artifact/sql/artifact.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("artifact-public-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("artifact.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // 内核建表 + 制品库插件建表（artifact）
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/artifact/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        storeRoot = root.resolve("store");
        files = new LocalFileStore(storeRoot.toString());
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
    }

    @Test
    void illegalTokenRejected() {
        assertEquals(1001, code(call("short-token")), "长度不对");
        assertEquals(1001, code(call("0123456789ABCDEF0123456789ABCDEF")), "大写不算（正则要求小写）");
        assertEquals(1001, code(call(null)), "无令牌");
    }

    @Test
    void unknownTokenRejected() {
        assertEquals(1004, code(call(TOKEN)));
    }

    @Test
    void softDeletedArtifactIsNotDownloadable() {
        insert(TOKEN, "whatever", "application/zip", 1);
        assertEquals(1004, code(call(TOKEN)), "已软删的制品令牌失效");
    }

    @Test
    void validTokenStreamsRawBytes() {
        byte[] content = "jar-bytes".getBytes(StandardCharsets.UTF_8);
        String key = files.save("ops/mock", "disguiser.jar", content);
        insert(TOKEN, key, "application/zip", 0);

        Object raw = call(TOKEN);
        RawBytes bytes = (RawBytes) raw;
        assertEquals(200, bytes.status());
        assertEquals("application/zip", bytes.contentType());
        assertArrayEquals(content, bytes.body(), "原始字节直出，不套信封");
    }

    @Test
    void missingMimeDefaultsToOctetStream() {
        byte[] content = "x".getBytes(StandardCharsets.UTF_8);
        String key = files.save("ops/mock", "blob", content);
        db.insert("insert into artifact (category, name, filename, store_key, mime, download_token,"
                + " is_deleted) values ('OTHER', 'blob', 'blob', ?, null, ?, 0)", List.of(key, TOKEN));

        assertEquals("application/octet-stream", ((RawBytes) call(TOKEN)).contentType());
    }

    @Test
    void unreadableBytesReturnBusinessError() {
        insert(TOKEN, "gone/key", "application/zip", 0);
        FileStore broken = new LocalFileStore(storeRoot.toString()) {
            @Override
            public byte[] read(String key) {
                throw new IllegalStateException("存储不可达");
            }
        };
        assertEquals(1006, code(call(TOKEN, broken)), "读字节抛异常 → 1006，不静默给空");
    }

    @Test
    void nullBytesReportMissingContent() {
        insert(TOKEN, "nil/key", "application/zip", 0);
        FileStore empty = new LocalFileStore(storeRoot.toString()) {
            @Override
            public byte[] read(String key) {
                return null;
            }
        };
        assertEquals(1004, code(call(TOKEN, empty)), "读回 null → 1004「内容缺失」");
    }

    /**
     * 制品库插件未启用 → 匿名下载口回**明确错误 1008**，不是 500 内部错。
     *
     * <p>S-209 的回归：早先用清单级 {@code requires: ["artifact"]}，依赖不满足会让**整个 ops 插件**
     * 不生效（连「运维中心」菜单都整个消失）；改成「点用点检」后，只有**真正用到制品的那条路径**
     * 报错。匿名口也是制品路径之一，故必须有守卫——且守卫的判据与用键一致。</p>
     */
    @Test
    void reportsClearErrorWhenArtifactLibraryAbsent() throws Exception {
        SqlCatalog.removeSource("artifact");
        try {
            assertEquals(1008, code(call(TOKEN)), "制品库不在 → 明确报错，不是 500");
        } finally {
            // 把制品库的 SQL 目录装回去（模拟「插件重新启用」）
            if (!SqlCatalog.keys().contains("artifact.byToken")) {
                SqlCatalog.loadText("artifact", Files.readString(
                        Path.of("app/modules/artifact/sql/artifact.sql"), StandardCharsets.UTF_8));
            }
        }
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void insert(String token, String storeKey, String mime, int deleted) {
        db.insert("insert into artifact (category, name, filename, store_key, mime, download_token,"
                        + " is_deleted) values ('MOCK', '挡板', 'f.jar', ?, ?, ?, ?)",
                List.of(storeKey, mime, token, deleted));
    }

    private static Object call(String token) {
        return call(token, files);
    }

    private static Object call(String token, FileStore store) {
        ScriptContext context = new ScriptContext(db, store);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.path = "/api/v1/public/artifacts/" + token;
        request.pathVars = new LinkedHashMap<>();
        if (token != null) {
            request.pathVars.put("token", token);
        }
        context.request = request;
        return new ArtifactPublicDownload().handle(context);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = env(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
