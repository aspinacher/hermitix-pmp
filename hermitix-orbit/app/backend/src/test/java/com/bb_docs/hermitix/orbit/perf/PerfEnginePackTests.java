package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.MultiPartForm;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 引擎安装包的**版本识别**与**匿名下载令牌**（S-158 P1）。
 *
 * <p>钉住三件事：① 版本名从**包内顶级目录**读（不让人填——执行机就是按目录名找 home 的）；
 * ② 上传即发 32 位十六进制令牌，且**匿名端点凭令牌能取到原始字节**；
 * ③ 令牌非法 / 不存在必须显式报错，而不是静默把别的东西吐出来。</p>
 *
 * <p>另一半钉**四条路由**与**两条读包路径**：列表回裸数组且不下发存储键；删除要连字节一起清；
 * 下载回 RawBytes 并按文件名推 MIME；zip 与 tar.gz 各走一条解析（tar.gz 读 512 字节 tar 头）。</p>
 *
 * <p>测试跑 **SQLite + 真 SQL 目录 + 真处理器**；二进制下载验的是「RawBytes 不走 JSON 信封」这条约定。</p>
 *
 * @author aspinacher
 * @since 2026-10-31
 */
class PerfEnginePackTests {

    private static Database database;
    private static DataAccess db;
    private static com.bb_docs.hermitix.orbit.data.FileStore files;

    /** 造一个「包内有一个顶级目录 apache-jmeter-9.9.9/」的最小 zip。 */
    private static byte[] jmeterZip(String topDir) throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(topDir + "/bin/jmeter"));
            zip.write("#!/bin/sh\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(topDir + "/README"));
            zip.write("hi\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    @BeforeAll
    static void openDatabase() throws Exception {
        // perf 上传现在把字节投进**制品库插件**（2026-11-06 退出内核）：artifact SQL 目录与 artifact 表都要就位
        if (!SqlCatalog.keys().contains("artifact.insert")) {
            SqlCatalog.loadText("artifact", Files.readString(
                    Path.of("app/modules/artifact/sql/artifact.sql"),
                    StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("spec-performance.engine.pack.insert")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"),
                    StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("perf-engine-pack-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("perf.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // 内核建表 + 制品库插件建表（artifact）+ 本插件建表
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"),
                StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/artifact/db/migration/V1__init.sql"),
                StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"),
                StandardCharsets.UTF_8));
        // 真 LocalFileStore（临时目录）：上传走它落字节，匿名下载再从它读回来
        files = new com.bb_docs.hermitix.orbit.data.LocalFileStore(root.resolve("files").toString());
        // **S-222**：上传包必须指明「属于哪个引擎」，而引擎要先在 `engine_registry` 表里存在（S-306 起真源）。
        // 故先种两条（jmeter / jdk）——本类测的是「引擎包」这条线，不测引擎清单本身。
        db.execute("insert into engine_registry (code, name, script_format, language, extension,"
                + " builtin, sort_order, is_deleted) values ('jmeter', 'JMeter', 'jmx', 'xml', 'jmx', 1, 0, 0)");
        db.execute("insert into engine_registry (code, name, script_format, language, extension,"
                + " builtin, sort_order, is_deleted) values ('jdk', 'JDK', 'text', 'plaintext', 'tar.gz', 1, 1, 0)");
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    private static ScriptContext ctx(String method, String path, Map<String, String> pathVars,
                                     Map<String, String> fields, MultiPartForm.UploadedFile file) {
        ScriptContext context = new ScriptContext(db, files);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        // 制品上传限平台管理员（ctx.requireAdmin()）——制品影响所有执行机，不是普通用户能传的
        user.put("roles", java.util.List.of("ADMIN"));
        context.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.fields = fields == null ? new LinkedHashMap<>() : fields;
        request.body = new LinkedHashMap<>();
        if (file != null) {
            request.files.put("file", file);
        }
        context.request = request;
        return context;
    }

    private static MultiPartForm.UploadedFile pack(String filename, byte[] content) {
        return new MultiPartForm.UploadedFile("file", filename, content);
    }

    /** 版本名从包内顶级目录读出来——这是「不让人填」的落点。 */
    @Test
    void versionComesFromTopLevelDirectoryNotFileName() {
        assertEquals("apache-jmeter-5.6.3",
                PerfEngineHandler.detectVersion("随便起的名字.zip", packContent("apache-jmeter-5.6.3/")));
        // 包内认不出时回落「文件名去扩展名」
        assertEquals("jdk-17.0.2",
                PerfEngineHandler.detectVersion("jdk-17.0.2.tar.gz", new byte[]{1, 2, 3}));
        assertNull(PerfEngineHandler.detectVersion(".zip", new byte[]{9}),
                "连文件名都推不出版本时须返回 null，让调用处显式报错");
    }

    /** zip 顶层目录解析：带 `./` 前缀、反斜杠都要能拿到第一段；`__MACOSX` 跳过（macOS 压缩常见）。 */
    @Test
    void topLevelExtractionHandlesPrefixes() {
        assertEquals("a", PerfEngineHandler.detectVersion("x.zip", packContent("./a/")));
        assertEquals("b", PerfEngineHandler.detectVersion("x.zip", packContent("b\\c\\")));
        // 包内只有 __MACOSX：跳过它、认不出 → 回落「文件名去扩展名」（而不是把 __MACOSX 当版本名）
        assertEquals("x", PerfEngineHandler.detectVersion("x.zip", packContent("__MACOSX/junk")));
    }

    private static byte[] packContent(String entry) {
        try {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                zip.putNextEntry(new ZipEntry(entry + "inner/file"));
                zip.write("x".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            return bytes.toByteArray();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    /** 上传即发令牌；匿名端点凭令牌取回**同一份字节**（平台不中转字节这条的验证起点）。 */
    @Test
    void uploadIssuesTokenAndAnonymousDownloadReturnsSameBytes() throws Exception {
        byte[] content = jmeterZip("apache-jmeter-9.9.9");
        Map<String, Object> created = dataOf(new PerfEngineHandler().handle(ctx("POST",
                "/api/v1/perf-engines", null,
                Map.of("engineCode", "jmeter"), pack("apache-jmeter-9.9.9.zip", content))));
        String token = String.valueOf(created.get("downloadToken"));
        assertEquals(32, token.length(), "令牌应是 32 位");
        assertTrue(token.matches("[0-9a-f]{32}"), "令牌应是十六进制（公开端点按此校验），实际：" + token);

        Object raw = new com.bb_docs.hermitix.orbit.artifact.ArtifactHandler().serveAnonymous(ctx("GET",
                "/api/v1/public/artifacts/" + token, Map.of("token", token), null, null));
        assertTrue(raw instanceof com.bb_docs.hermitix.orbit.spi.RawBytes,
                "匿名下载必须回 RawBytes（原始字节、不套 JSON 信封），否则二进制会被 UTF-8 转坏");
        assertEquals(content.length,
                ((com.bb_docs.hermitix.orbit.spi.RawBytes) raw).body().length, "字节数应一致");
        assertEquals("application/zip",
                ((com.bb_docs.hermitix.orbit.spi.RawBytes) raw).contentType());
    }

    /** 令牌不对必须显式报错，不能静默吐别的东西。 */
    @Test
    void anonymousDownloadRejectsBadToken() {
        com.bb_docs.hermitix.orbit.artifact.ArtifactHandler routes =
                new com.bb_docs.hermitix.orbit.artifact.ArtifactHandler();
        Object bad = routes.serveAnonymous(ctx("GET",
                "/api/v1/public/artifacts/tooshort", Map.of("token", "tooshort"), null, null));
        assertEquals(1001, codeOf(bad), "非法形态的令牌应先被拦下");

        Object missing = routes.serveAnonymous(ctx("GET",
                "/api/v1/public/artifacts/" + "0".repeat(32),
                Map.of("token", "0".repeat(32)), null, null));
        assertEquals(1004, codeOf(missing), "库里没有这个令牌应回 1004");
    }

    /** 同 kind 同版本只留一条：重复上传报 1005，不悄悄堆两份。 */
    @Test
    void duplicateKindAndVersionRejected() throws Exception {
        // 两次传**同一个 zip 包**（版本名从包内顶级目录 dup-1.0 读出，与文件名无关）
        byte[] content = jmeterZip("dup-1.0");
        new PerfEngineHandler().handle(ctx("POST", "/api/v1/perf-engines", null,
                Map.of("engineCode", "jdk"), pack("one.zip", content)));
        Object again = new PerfEngineHandler().handle(ctx("POST", "/api/v1/perf-engines", null,
                Map.of("engineCode", "jdk"), pack("two.zip", content)));
        assertEquals(1005, codeOf(again), "同 kind 同版本重复上传应冲突");
        assertEquals(1, db.count("select count(*) from engine_pack where engine_code = 'jdk'"));
    }

    /** 非官方包形态（扩展名不对）要在入口就拦掉。 */
    @Test
    void rejectsNonArchiveExtension() {
        Object result = new PerfEngineHandler().handle(ctx("POST", "/api/v1/perf-engines", null,
                Map.of("engineCode", "jmeter"), pack("notes.txt", new byte[]{1})));
        assertEquals(1001, codeOf(result));
    }

    /** `kind` 必须是已知的两种——这是「引擎包语义」不是任意文件堆。 */
    @Test
    void rejectsUnknownKind() throws Exception {
        Object result = new PerfEngineHandler().handle(ctx("POST", "/api/v1/perf-engines", null,
                Map.of("engineCode", "k6"), pack("k6.zip", jmeterZip("k6-1.0"))));
        assertEquals(1001, codeOf(result));
        assertNull(db.one("select id from engine_pack where engine_code = 'k6'"),
                "未知 kind 不得落库");
    }

    // ---------- 列表 / 删除 / 下载 ----------

    /** 列表口回**裸数组**（不是 {list,total}），且不下发存储键——那是内部信息。 */
    @Test
    void listExposesPacksWithoutStoreKey() throws Exception {
        long id = upload("jmeter", "apache-jmeter-8.8.8.zip", jmeterZip("apache-jmeter-8.8.8"));

        Object raw = new PerfEngineHandler().handle(ctx("GET", "/api/v1/perf-engines", null, null, null));
        Object data = ((Map<?, ?>) raw).get("data");
        assertTrue(data instanceof List, "列表口应是裸数组");
        Map<?, ?> mine = ((List<?>) data).stream().map(row -> (Map<?, ?>) row)
                .filter(row -> ((Number) row.get("id")).longValue() == id).findFirst().orElse(null);
        assertNotNull(mine, "刚传的包应出现在列表里");
        assertEquals("apache-jmeter-8.8.8", mine.get("version"));
        assertFalse(mine.containsKey("storeKey"), "列表不下发存储键");
    }

    /**
     * 删除登记行；**字节不删**（S-234 P0 改了这条语义）。
     *
     * <p><b>为什么改</b>：字节的**所有者是制品库**（{@code engine_pack.artifact_id} 指向
     * {@code artifact.id}，字节存在制品库那份的存储键下）。此前这里把字节删了、**制品行却还活着**
     * ⇒ 制品库里「这个包在」，下载口却回「文件不可读」——<b>同一个包两处说法相反</b>。
     * 且删的是**制品库那条记录指向的字节**：那个包若同时被别的消费方引用，字节一删，别的消费方一起坏。
     * ⇒ 字节的生死归制品库（删制品时统一处理），本域只删自己的**登记行**。</p>
     */
    @Test
    void deleteRemovesRowButKeepsBytesOwnedByArtifactLibrary() throws Exception {
        long id = upload("jdk", "jdk-8.8.8.zip", jmeterZip("jdk-8.8.8"));
        String storeKey = String.valueOf(db.one(
                "select store_key as k from engine_pack where id = ?", List.of(id)).get("k"));
        assertEquals(1, fileExists(storeKey), "上传后存储里应有这份字节");

        Object deleted = new PerfEngineHandler().handle(ctx("DELETE", "/api/v1/perf-engines/" + id,
                Map.of("id", String.valueOf(id)), null, null));
        assertEquals(Boolean.TRUE, dataOf(deleted).get("deleted"));
        assertNull(db.one("select id from engine_pack where id = ?", List.of(id)), "登记行应删掉");
        assertEquals(1, fileExists(storeKey),
                "**字节不删**——它归制品库管（制品行还在，删了会让制品库说「在」而下载口说「文件不可读」）");
        assertEquals(1004, codeOf(new PerfEngineHandler().handle(ctx("GET",
                "/api/v1/perf-engines/" + id + "/download", Map.of("id", String.valueOf(id)), null, null))));
    }

    @Test
    void deleteUnknownPackRejected() {
        Object result = new PerfEngineHandler().handle(ctx("DELETE", "/api/v1/perf-engines/99999999",
                Map.of("id", "99999999"), null, null));
        assertEquals(1004, codeOf(result));
    }

    /**
     * **被场景选用的包删不掉**（S-234 P0）。
     *
     * <p>此前删包不查引用 ⇒ 场景的 {@code *_pack_id} 变成悬空 id：运行期不炸
     * （版本名是物化值，还在），但「高级配置页里那个包选项消失了」，再保存场景时无法回填
     * ——<b>故障延后到保存时才暴露</b>，且现象与原因隔着好几层。</p>
     */
    @Test
    void deleteRejectsPackUsedByScene() throws Exception {
        long id = upload("jmeter", "apache-jmeter-4.4.4.zip", jmeterZip("apache-jmeter-4.4.4"));
        // 场景选用了这个包（表 perf_scenario_engine 的两个包列）
        db.execute("insert into perf_scenario_engine (scenario_id, jmeter_pack_id)"
                + " values (1, ?)", List.of(id));

        Object result = new PerfEngineHandler().handle(ctx("DELETE", "/api/v1/perf-engines/" + id,
                Map.of("id", String.valueOf(id)), null, null));
        assertEquals(1005, codeOf(result), "被场景选用的包删不掉（1005 资源冲突）");
        assertNotNull(db.one("select id from engine_pack where id = ?", List.of(id)),
                "登记行还在（没被删）");
    }

    /** 同一个包既当引擎包又当 JDK 包被选中 ⇒ 计数为 2，拦得住。 */
    @Test
    void deleteRejectsPackUsedInBothSlotTypes() throws Exception {
        long id = upload("jmeter", "apache-jmeter-3.3.3.zip", jmeterZip("apache-jmeter-3.3.3"));
        // `perf_scenario_engine` 的主键是 scenario_id（一个场景一行），故用不同的场景 id
        db.execute("insert into perf_scenario_engine (scenario_id, jmeter_pack_id, jdk_pack_id)"
                + " values (2, ?, ?)", List.of(id, id));

        Object result = new PerfEngineHandler().handle(ctx("DELETE", "/api/v1/perf-engines/" + id,
                Map.of("id", String.valueOf(id)), null, null));
        assertEquals(1005, codeOf(result), "两个包列都算引用");
    }

    /** 下载回 RawBytes（原始字节 + 按文件名推的 MIME）；库里没有则 1004。 */
    @Test
    void downloadReturnsRawBytesAndRejectsMissing() throws Exception {
        byte[] content = jmeterZip("apache-jmeter-7.7.7");
        long id = upload("jmeter", "apache-jmeter-7.7.7.zip", content);

        Object raw = new PerfEngineHandler().handle(ctx("GET", "/api/v1/perf-engines/" + id + "/download",
                Map.of("id", String.valueOf(id)), null, null));
        assertTrue(raw instanceof com.bb_docs.hermitix.orbit.spi.RawBytes, "下载口必须回 RawBytes");
        com.bb_docs.hermitix.orbit.spi.RawBytes bytes = (com.bb_docs.hermitix.orbit.spi.RawBytes) raw;
        assertEquals(200, bytes.status());
        assertEquals("application/zip", bytes.contentType());
        assertEquals(content.length, bytes.body().length, "字节数应与上传一致");

        assertEquals(1004, codeOf(new PerfEngineHandler().handle(ctx("GET",
                "/api/v1/perf-engines/99999999/download", Map.of("id", "99999999"), null, null))));
    }

    /** tar.gz 走**另一条**解析路径（读 512 字节 tar 头）；MIME 是 gzip 而不是 zip。 */
    @Test
    void tarGzVersionAndGzipContentType() throws Exception {
        byte[] content = tarGz("jdk-17.0.2/");
        long id = upload("jdk", "openjdk-17.0.2_linux-x64_bin.tar.gz", content);
        assertEquals("jdk-17.0.2", String.valueOf(db.one(
                "select version as v from engine_pack where id = ?", List.of(id)).get("v")),
                "版本名从包内顶级目录读（tar.gz 头）");

        Object raw = new PerfEngineHandler().handle(ctx("GET", "/api/v1/perf-engines/" + id + "/download",
                Map.of("id", String.valueOf(id)), null, null));
        assertEquals("application/gzip",
                ((com.bb_docs.hermitix.orbit.spi.RawBytes) raw).contentType(), ".tar.gz 的 MIME 是 gzip");
    }

    /** 入口三连拦：没给 file、内容空、kind 空，都必须在读包之前报 1001。 */
    @Test
    void uploadGuardsRejectBeforeReadingPack() {
        assertEquals(1001, codeOf(new PerfEngineHandler().handle(ctx("POST", "/api/v1/perf-engines",
                null, Map.of("engineCode", "jmeter"), null))), "没给 file");
        assertEquals(1001, codeOf(new PerfEngineHandler().handle(ctx("POST", "/api/v1/perf-engines",
                null, Map.of("engineCode", "jmeter"), pack("a.zip", new byte[0])))), "内容为空");
        assertEquals(1001, codeOf(new PerfEngineHandler().handle(ctx("POST", "/api/v1/perf-engines",
                null, Map.of("engineCode", ""), pack("a.zip", new byte[]{1})))), "kind 空");
    }

    /** 没给文件名时按 kind 兜一个后缀，好让扩展名校验能过；版本仍从包内读。 */
    @Test
    void blankFileNameFallsBackToKindSuffix() throws Exception {
        Map<String, Object> created = dataOf(new PerfEngineHandler().handle(ctx("POST",
                "/api/v1/perf-engines", null, Map.of("engineCode", "jmeter"),
                pack("", jmeterZip("apache-jmeter-6.6.6")))));
        assertEquals("engine.zip", created.get("filename"));
        assertEquals("apache-jmeter-6.6.6", created.get("version"));
    }

    // ---------- S-209：制品库不在时的粒度 ----------

    /**
     * 制品库插件未启用 → **只有上传这条路**报错（1008「服务不可用」，不是 500 内部错）。
     *
     * <p>上传要往制品库里投字节，制品库不在就投不进去；列表 / 下载 / 删除读的是本域
     * {@code engine_pack} 表，与制品库无关，**照常可用**。</p>
     */
    @Test
    void uploadReportsClearErrorWhenArtifactLibraryAbsent() throws Exception {
        long existing = upload("jmeter", "apache-jmeter-5.5.5.zip", jmeterZip("apache-jmeter-5.5.5"));
        SqlCatalog.removeSource("artifact");
        try {
            Object raw = new PerfEngineHandler().handle(ctx("POST", "/api/v1/perf-engines",
                    null, Map.of("engineCode", "jmeter"), pack("apache-jmeter-6.6.7.zip", jmeterZip("apache-jmeter-6.6.7"))));
            assertEquals(1008, codeOf(raw), "制品库不在 → 明确报错，不是 500");

            // **其它能力照常**：列表读本域表，不受制品库影响
            Object listed = new PerfEngineHandler().handle(ctx("GET", "/api/v1/perf-engines", null, Map.of(), null));
            assertEquals(0, codeOf(listed), "列表照常可用");
            assertTrue(((List<?>) ((Map<?, ?>) listed).get("data")).size() >= 1, "本域的登记行还在");
            assertTrue(SqlCatalog.keys().contains("spec-performance.engine.pack.list"),
                    "本域 SQL 目录不被牵连");

            // 删除也照常（走本域表）
            Object removed = new PerfEngineHandler().handle(ctx("DELETE",
                    "/api/v1/perf-engines/" + existing, Map.of("id", String.valueOf(existing)), Map.of(), null));
            assertEquals(0, codeOf(removed), "删除照常可用");
        } finally {
            if (!SqlCatalog.keys().contains("artifact.insert")) {
                SqlCatalog.loadText("artifact", Files.readString(
                        Path.of("app/modules/artifact/sql/artifact.sql"), StandardCharsets.UTF_8));
            }
        }
    }

    // ---------- 夹具 ----------

    /** 传一个包并回登记行 id（版本名由调用方给的包内容决定）。 */
    private static long upload(String kind, String filename, byte[] content) throws Exception {
        return ((Number) dataOf(new PerfEngineHandler().handle(ctx("POST", "/api/v1/perf-engines",
                null, Map.of("engineCode", kind), pack(filename, content)))).get("id")).longValue();
    }

    /** 存储里这份字节还在就回 1，不在回 0（`files.read` 找不到会抛）。 */
    private static int fileExists(String storeKey) {
        try {
            files.read(storeKey);
            return 1;
        } catch (RuntimeException gone) {
            return 0;
        }
    }

    /** 一个最小 tar.gz：512 字节 tar 头（文件名字段在偏移 0）+ 512 字节空块。 */
    private static byte[] tarGz(String entryName) throws Exception {
        byte[] tar = new byte[1024];
        byte[] name = entryName.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(name, 0, tar, 0, name.length);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(out)) {
            gz.write(tar);
        }
        return out.toByteArray();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    private static int codeOf(Object envelope) {
        return ((Number) ((Map<String, Object>) envelope).get("code")).intValue();
    }
}
