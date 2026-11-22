package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.FileStore;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.RawBytes;
import com.bb_docs.hermitix.orbit.web.MultiPartForm;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link PerfEngineHandler} 处理器层测试（TD-1 第二十二批，S-234 / S-306 家族补面）。
 *
 * <p>夹具口径与同包 {@code PerfEnginePackTests} 一致：真 SQLite/H2 + 真 SQL 目录
 * （spec-performance + artifact）+ 内核基线建表 + 真 {@link LocalFileStore}。本类补的是
 * PerfEnginePackTests 没够到的分支面：</p>
 *
 * <ul>
 *   <li>清单的 <b>domain 维度</b>（S-306：?domain= 按域过滤、缺省全域）；</li>
 *   <li>上传的 <b>domain 字段</b>与非 PERF 域引擎校验（{@code engineExists} 的非 PERF 早退）；</li>
 *   <li>{@code engine_registry} 表不在时的<b>配置清单回落</b>（老库 / 测试库形态）；</li>
 *   <li>{@code pack_detect} 规则族（39 册 §四件③）：versionRegex 抽语义版本（捕获组 1 /
 *       全匹配 / 不匹配报错带包内顶级条目清单）、versionFrom 非 topdir 与坏 JSON 回落通用识别、
 *       archive 记号族（tgz 一族 / 未认识记号回落全集）；</li>
 *   <li>{@code topEntriesOf} 的 zip 与 tar.gz 两条走流（含 __MACOSX 跳过、tar 512 字节头遍历）、
 *       gzip 打不开时的「读不出」兜底；</li>
 *   <li>制品分类的两条来路：{@code artifact_category} 表里有 ENGINE（数据化裁定，S-224）与
 *       目录 key 缺席时的回落；</li>
 *   <li>本处理器自己的<b>匿名令牌下载口</b>（PerfEnginePackTests 测的是制品库那个口）——
 *       顺带钉住 **S-317**：byToken SQL 的 store_key 此前裸列名（回 "store_key"），
 *       handler 按驼峰 "storeKey" 取 ⇒ 恒为 null，合法令牌也永远「文件不存在」；
 *       SQL 补别名（与 pack.get 同形）后由本类钉住回归。</li>
 * </ul>
 *
 * <p>不追（与既有登记同口径）：512MB 超限分支要真造 512MB+ 数组，太重，且与「内容为空」
 * 同码 1001、契约已被空内容用例钉住；{@code contentTypeOf} 的 octet-stream 分支在
 * 「扩展名白名单」闸后不可达（落库文件名必是 zip / tar.gz / tgz）；{@code sha256} 的
 * catch 对 JDK 必备算法不可达。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class EnginePackHandlerTests {

    private static Database database;
    private static DataAccess db;
    private static FileStore files;
    private static String baselineScript;
    private static String perfV1Script;
    private static String artifactSql;

    @BeforeAll
    static void openDatabase() throws Exception {
        baselineScript = Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"),
                StandardCharsets.UTF_8);
        perfV1Script = Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"),
                StandardCharsets.UTF_8);
        artifactSql = Files.readString(
                Path.of("app/modules/artifact/sql/artifact.sql"), StandardCharsets.UTF_8);
        if (!SqlCatalog.keys().contains("artifact.insert")) {
            SqlCatalog.loadText("artifact", artifactSql);
        }
        if (!SqlCatalog.keys().contains("spec-performance.engine.pack.insert")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"),
                    StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("engine-pack-handler-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("enginepack.db").toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        files = new LocalFileStore(root.resolve("files").toString());
        database.runScript(baselineScript);
        database.runScript(Files.readString(
                Path.of("app/modules/artifact/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(perfV1Script);
        seedEngines();
    }

    /** 种三条引擎：PERF 域 jmeter / jdk（pack_detect 缺省＝通用识别）+ MOCK 域 httpbin。 */
    private static void seedEngines() {
        db.execute("delete from engine_registry");
        db.execute("insert into engine_registry (domain_code, code, name, kind, script_format, language,"
                + " extension, builtin, sort_order, is_deleted) values"
                + " ('PERF', 'jmeter', 'JMeter', 'jmeter', 'jmx', 'xml', 'jmx', 1, 0, 0)");
        db.execute("insert into engine_registry (domain_code, code, name, kind, script_format, language,"
                + " extension, builtin, sort_order, is_deleted) values"
                + " ('PERF', 'jdk', 'JDK', 'jdk', 'text', 'plaintext', 'tar.gz', 1, 1, 0)");
        db.execute("insert into engine_registry (domain_code, code, name, kind, script_format, language,"
                + " extension, builtin, sort_order, is_deleted) values"
                + " ('MOCK', 'httpbin', 'HttpBin', 'httpbin', 'json', 'json', 'json', 0, 2, 0)");
    }

    /**
     * 全表清（TestTemp 的 H2 文件库**跨跑复用**——上次失败运行残留的 engine_pack 行会让
     * 「重复包 1005」判定假红，见 04 日志第二十一批坑②）；pack_detect 一并复位。
     */
    @BeforeEach
    void clean() {
        db.execute("delete from engine_pack");
        db.execute("delete from artifact");
        db.execute("delete from artifact_category");
        seedEngines();
    }
    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    // ── 造包 ────────────────────────────────────────────────────────────

    /** 最小 zip：一个顶级目录 + 两个文件（官方发布包的形状：apache-jmeter-5.6.3.zip）。 */
    private static byte[] zipOf(String topDir, String... extraTopDirs) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(topDir + "/bin/jmeter"));
            zip.write("#!/bin/sh\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(topDir + "/README"));
            zip.write("hi\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (String extra : extraTopDirs) {
                zip.putNextEntry(new ZipEntry(extra + "/file"));
                zip.write("x".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    /**
     * 真 tar.gz：每个条目一个 512 字节头（文件名偏移 0、八进制 size 偏移 124）+ 数据块 + 两个终止块。
     * 处理器只读文件名与 size（不验校验和），头里其余字段留零即可。
     */
    private static byte[] tarGzOf(String[]... entries) throws Exception {
        ByteArrayOutputStream tar = new ByteArrayOutputStream();
        for (String[] entry : entries) {
            byte[] name = entry[0].getBytes(StandardCharsets.UTF_8);
            long size = Long.parseLong(entry[1]);
            byte[] header = new byte[512];
            System.arraycopy(name, 0, header, 0, Math.min(name.length, 100));
            String octal = String.format("%011o", size);
            System.arraycopy(octal.getBytes(StandardCharsets.US_ASCII), 0, header, 124, 11);
            tar.write(header);
            tar.write(new byte[(int) size]);
            int pad = (int) ((512 - (size % 512)) % 512);
            tar.write(new byte[pad]);
        }
        tar.write(new byte[1024]);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(tar.toByteArray());
        }
        return out.toByteArray();
    }

    private static MultiPartForm.UploadedFile pack(String filename, byte[] content) {
        return new MultiPartForm.UploadedFile("file", filename, content);
    }

    // ── 夹具：直调 handler ──────────────────────────────────────────────

    private static ScriptContext ctx(String method, String path, Map<String, String> pathVars,
                                     Map<String, String> params, Map<String, String> fields,
                                     MultiPartForm.UploadedFile file) {
        ScriptContext context = new ScriptContext(db, files);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        user.put("roles", List.of("ADMIN"));
        context.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : new LinkedHashMap<>(pathVars);
        request.params = params == null ? new LinkedHashMap<>() : new LinkedHashMap<>(params);
        request.fields = fields == null ? new LinkedHashMap<>() : new LinkedHashMap<>(fields);
        request.body = new LinkedHashMap<>();
        if (file != null) {
            request.files.put("file", file);
        }
        context.request = request;
        return context;
    }

    private static Object call(String method, String path, Map<String, String> pathVars,
                               Map<String, String> params, Map<String, String> fields,
                               MultiPartForm.UploadedFile file) {
        return new PerfEngineHandler().handle(ctx(method, path, pathVars, params, fields, file));
    }

    /** 上传一个包（domain 缺省 PERF），回登记行 id（调用方保证会成功）。 */
    private static long upload(String domain, String engineCode, String filename, byte[] content)
            throws Exception {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("engineCode", engineCode);
        if (domain != null) {
            fields.put("domain", domain);
        }
        Object envelope = call("POST", "/api/v1/engine-packs", null, null, fields,
                pack(filename, content));
        Map<String, Object> data = dataOf(envelope);
        assertNotNull(data, "上传应成功，实际信封：" + envelope);
        return ((Number) data.get("id")).longValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOf(Object envelope) {
        return (List<Map<String, Object>>) ((Map<String, Object>) envelope).get("data");
    }

    private static int codeOf(Object envelope) {
        return ((Number) ((Map<String, Object>) envelope).get("code")).intValue();
    }

    private static String messageOf(Object envelope) {
        return String.valueOf(((Map<String, Object>) envelope).get("message"));
    }

    // ── 清单：domain 维度 ───────────────────────────────────────────────

    /** ?domain= 按域过滤；缺省＝全域（兼容旧调用与冒烟脚本），domainCode 随行下发。 */
    @Test
    void listFiltersByDomainAndDefaultsToAllDomains() throws Exception {
        long perfId = upload(null, "jmeter", "apache-jmeter-5.6.3.zip", zipOf("apache-jmeter-5.6.3"));
        long mockId = upload("MOCK", "httpbin", "httpbin-1.0.zip", zipOf("httpbin-1.0"));

        List<Map<String, Object>> all = listOf(call("GET", "/api/v1/engine-packs", null, null, null, null));
        assertTrue(all.stream().anyMatch(row -> ((Number) row.get("id")).longValue() == perfId));
        assertTrue(all.stream().anyMatch(row -> ((Number) row.get("id")).longValue() == mockId),
                "缺省不带 domain 应回全域");
        assertTrue(all.stream().noneMatch(row -> row.containsKey("storeKey")), "列表不下发存储键");

        Map<String, String> mockOnly = new LinkedHashMap<>();
        mockOnly.put("domain", "MOCK");
        List<Map<String, Object>> mock = listOf(call("GET", "/api/v1/engine-packs", null, mockOnly, null, null));
        assertEquals(1, mock.size(), "MOCK 域只回自己的包");
        assertEquals("httpbin", mock.get(0).get("engineCode"));
        assertEquals("MOCK", mock.get(0).get("domainCode"));

        Map<String, String> perfOnly = new LinkedHashMap<>();
        perfOnly.put("domain", "PERF");
        List<Map<String, Object>> perf = listOf(call("GET", "/api/v1/engine-packs", null, perfOnly, null, null));
        assertTrue(perf.stream().noneMatch(row -> ((Number) row.get("id")).longValue() == mockId),
                "PERF 域看不到 MOCK 域的包");
    }

    // ── 上传：版本识别与登记 ────────────────────────────────────────────

    /** apache-jmeter-5.6.3.zip → 版本名自动识别为 apache-jmeter-5.6.3（不让人填）。 */
    @Test
    void uploadZipDetectsVersionFromTopLevelDirectory() throws Exception {
        byte[] content = zipOf("apache-jmeter-5.6.3");
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("engineCode", "jmeter");
        Map<String, Object> created = dataOf(call("POST", "/api/v1/engine-packs", null, null, fields,
                pack("apache-jmeter-5.6.3a.zip", content)));

        assertEquals("apache-jmeter-5.6.3", created.get("version"));
        assertEquals("jmeter", created.get("engineCode"));
        assertEquals("apache-jmeter-5.6.3a.zip", created.get("filename"));
        assertEquals(content.length, ((Number) created.get("sizeBytes")).intValue());
        assertTrue(String.valueOf(created.get("downloadToken")).matches("[0-9a-f]{32}"), "发 32 位十六进制令牌");
        assertNotNull(created.get("artifactId"), "字节投进制品库，回制品 id");

        Map<String, Object> row = db.one("select domain_code, store_key, sha256, uploader"
                        + " from engine_pack where id = ?",
                Arrays.asList(((Number) created.get("id")).longValue()));
        assertEquals("PERF", row.get("domain_code"), "domain 缺省落 PERF");
        assertNotNull(row.get("store_key"), "存储键只落库不下发");
        assertEquals(64, String.valueOf(row.get("sha256")).length(), "落 64 位 sha256");
        assertEquals("alice", row.get("uploader"));
        // 制品行也在（同事务两条 insert）
        assertEquals(1, db.count("select count(*) from artifact where id = ?",
                Arrays.asList(((Number) created.get("artifactId")).longValue())));
    }

    /** 同域同引擎同版本只留一条：重复包 1005，不悄悄堆两份。 */
    @Test
    void duplicatePackRejectedWith1005() throws Exception {
        byte[] content = zipOf("apache-jmeter-2.2.2");
        upload(null, "jmeter", "one.zip", content);
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("engineCode", "jmeter");
        Object again = call("POST", "/api/v1/engine-packs", null, null, fields, pack("two.zip", content));
        assertEquals(1005, codeOf(again), "重复包冲突 1005");
        assertEquals(1, db.count("select count(*) from engine_pack where engine_code = 'jmeter'"
                + " and version = 'apache-jmeter-2.2.2'"), "库里只有一条登记");
    }

    // ── 删除：在 / 不在 ────────────────────────────────────────────────

    /** 删除登记行（字节归制品库、不删）；不存在的 id 回 1004。 */
    @Test
    void deleteRemovesRegistrationOnlyAndMissingIs1004() throws Exception {
        long id = upload(null, "jdk", "jdk-1.0.zip", zipOf("jdk-1.0"));
        Map<String, Object> row = db.one("select artifact_id, store_key"
                + " from engine_pack where id = ?", Arrays.asList(id));

        Object removed = call("DELETE", "/api/v1/engine-packs/" + id,
                Map.of("id", String.valueOf(id)), null, null, null);
        assertEquals(Boolean.TRUE, dataOf(removed).get("deleted"));
        assertEquals(0, db.count("select count(*) from engine_pack where id = ?", Arrays.asList(id)),
                "登记行已删");
        assertEquals(1, db.count("select count(*) from artifact where id = ?",
                Arrays.asList(row.get("artifact_id"))), "制品行还在（字节归制品库管）");
        try {
            files.read(String.valueOf(row.get("store_key")));
        } catch (RuntimeException gone) {
            throw new AssertionError("字节不应被删", gone);
        }

        assertEquals(1004, codeOf(call("DELETE", "/api/v1/engine-packs/999999",
                Map.of("id", "999999"), null, null, null)), "不在的包 1004");
    }

    // ── 引擎校验：域维度与配置回落 ──────────────────────────────────────

    /** 非 PERF 域里不存在的引擎：配置清单是 PERF 专属回落，非 PERF 域直接 1001。 */
    @Test
    void uploadRejectsEngineUnknownInNonPerfDomain() throws Exception {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("engineCode", "jmeter");
        fields.put("domain", "MOCK");
        Object result = call("POST", "/api/v1/engine-packs", null, null, fields,
                pack("apache-jmeter-9.1.1.zip", zipOf("apache-jmeter-9.1.1")));
        assertEquals(1001, codeOf(result), "MOCK 域没有 jmeter");
        assertTrue(messageOf(result).contains("引擎不存在：jmeter"));
        assertEquals(0, db.count("select count(*) from engine_pack where engine_code = 'jmeter'"
                + " and domain_code = 'MOCK'"), "不得落库");
    }

    /**
     * {@code engine_registry} 表不在（老库 / 测试库形态）→ 回落 {@code perf.engines}
     * 配置清单（PERF 域），上传照常成功。
     */
    @Test
    void uploadFallsBackToConfigEngineListWhenRegistryTableMissing() throws Exception {
        db.execute("drop table engine_registry");
        try {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("engineCode", "jmeter");
            Object created = call("POST", "/api/v1/engine-packs", null, null, fields,
                    pack("apache-jmeter-8.1.4.zip", zipOf("apache-jmeter-8.1.4")));
            assertEquals(0, codeOf(created), "表不在不应把上传整个堵死，实际：" + messageOf(created));
            assertEquals("apache-jmeter-8.1.4", dataOf(created).get("version"));
        } finally {
            // 恢复建表 + 种子（V1 幂等可重放；perf_engine 无种子行，登记行由本夹具补种）
            database.runScript(perfV1Script);
            seedEngines();
        }
    }

    // ── pack_detect 规则族（39 册 §四件③） ─────────────────────────────

    /** versionRegex 抽语义版本：捕获组 1 优先；无捕获组取全匹配。 */
    @Test
    void packDetectVersionRegexExtractsSemanticVersion() throws Exception {
        db.execute("update engine_registry set pack_detect = ? where domain_code = 'PERF' and code = 'jmeter'",
                Arrays.asList("{\"archive\":\"zip\",\"versionFrom\":\"topdir\",\"versionRegex\":\"(?i)apache-jmeter-([0-9.]+)\"}"));
        db.execute("update engine_registry set pack_detect = ? where domain_code = 'PERF' and code = 'jdk'",
                Arrays.asList("{\"archive\":\"tar.gz\",\"versionFrom\":\"topdir\",\"versionRegex\":\"jdk-[0-9.]+\"}"));
        try {
            long id = upload(null, "jmeter", "apache-jmeter-5.6.3b.zip", zipOf("apache-jmeter-5.6.3"));
            assertEquals("5.6.3", db.one("select version as v from engine_pack where id = ?",
                            Arrays.asList(id)).get("v"),
                    "捕获组 1（语义版本），不是顶级目录名");

            byte[] jdkPack = tarGzOf(new String[]{"jdk-17.0.2/", "0"});
            long jdkId = upload(null, "jdk", "openjdk-17.0.2.tar.gz", jdkPack);
            assertEquals("jdk-17.0.2", db.one("select version as v from engine_pack where id = ?",
                            Arrays.asList(jdkId)).get("v"),
                    "无捕获组取全匹配");
        } finally {
            db.execute("update engine_registry set pack_detect = null");
        }
    }

    /** versionRegex 不匹配顶级目录名 = 识别失败：1001 且带包内顶级条目清单与规则回显。 */
    @Test
    void packDetectRegexNoMatchReportsTopEntries() throws Exception {
        db.execute("update engine_registry set pack_detect = ? where domain_code = 'PERF' and code = 'jmeter'",
                Arrays.asList("{\"archive\":\"zip\",\"versionFrom\":\"topdir\",\"versionRegex\":\"^(nomatch)$\"}"));
        try {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("engineCode", "jmeter");
            Object result = call("POST", "/api/v1/engine-packs", null, null, fields,
                    pack("x.zip", zipOf("dir-a", "dir-b", "__MACOSX/junk")));
            assertEquals(1001, codeOf(result));
            String message = messageOf(result);
            assertTrue(message.contains("dir-a、dir-b"), "排障信息要列出顶级条目，实际：" + message);
            assertFalse(message.contains("__MACOSX"), "macOS 压缩垃圾不进清单");
            assertTrue(message.contains("versionRegex=^(nomatch)$"), "回显识别规则");
            assertEquals(0, db.count("select count(*) from engine_pack where version = 'dir-a'"),
                    "识别失败不得落库");
        } finally {
            db.execute("update engine_registry set pack_detect = null");
        }
    }

    /** tar.gz 的规则不匹配：排障信息沿 512 字节 tar 头走流列出顶级条目。 */
    @Test
    void packDetectRegexNoMatchOnTarGzListsTarEntries() throws Exception {
        db.execute("update engine_registry set pack_detect = ? where domain_code = 'PERF' and code = 'jdk'",
                Arrays.asList("{\"archive\":\"tar.gz\",\"versionFrom\":\"topdir\",\"versionRegex\":\"^nomatch$\"}"));
        try {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("engineCode", "jdk");
            byte[] pack = tarGzOf(
                    new String[]{"tools/", "5"},
                    new String[]{"docs/", "0"});
            Object result = call("POST", "/api/v1/engine-packs", null, null, fields,
                    pack("jdk.tar.gz", pack));
            assertEquals(1001, codeOf(result));
            String message = messageOf(result);
            assertTrue(message.contains("tools、docs"), "tar 条目要被列出来，实际：" + message);
        } finally {
            db.execute("update engine_registry set pack_detect = null");
        }
    }

    /** versionFrom 不是 topdir / 坏 JSON：规则视同未配置 → 通用识别，上传不被堵死。 */
    @Test
    void packDetectUnknownVersionFromOrBadJsonFallsBackToGeneric() throws Exception {
        String[] rules = {"{\"versionFrom\":\"bottom\"}", "{oops,不是 JSON"};
        String[] topDirs = {"apache-jmeter-1.2.3", "apache-jmeter-1.2.4"};
        try {
            for (int i = 0; i < rules.length; i++) {
                db.execute("update engine_registry set pack_detect = ? where domain_code = 'PERF' and code = 'jmeter'",
                        Arrays.asList(rules[i]));
                Map<String, String> fields = new LinkedHashMap<>();
                fields.put("engineCode", "jmeter");
                Object result = call("POST", "/api/v1/engine-packs", null, null, fields,
                        pack("openjmeter-1.2." + (i + 3) + ".tar.gz",
                                tarGzOf(new String[]{topDirs[i] + "/", "0"})));
                assertEquals(0, codeOf(result), "规则 " + rules[i] + " 应视同未配置：" + messageOf(result));
                assertEquals(topDirs[i], dataOf(result).get("version"), "通用识别＝顶级目录名");
            }
        } finally {
            db.execute("update engine_registry set pack_detect = null");
        }
    }

    /** archive 记号族：tgz 接受 .tar.gz/.tgz；没认识的记号回落通用全集。 */
    @Test
    void packDetectArchiveTokenForms() throws Exception {
        db.execute("update engine_registry set pack_detect = ? where domain_code = 'PERF' and code = 'jmeter'",
                Arrays.asList("{\"archive\":\"tgz\",\"versionFrom\":\"topdir\"}"));
        try {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("engineCode", "jmeter");
            Object zipResult = call("POST", "/api/v1/engine-packs", null, null, fields,
                    pack("x.zip", zipOf("jmeter-1.0")));
            assertEquals(1001, codeOf(zipResult), "规则只收 tgz 一族，.zip 拒收");
            assertTrue(messageOf(zipResult).contains("识别规则来自引擎「jmeter」的 pack_detect"),
                    "规则版拒收要说明来路，实际：" + messageOf(zipResult));

            byte[] tgz = tarGzOf(new String[]{"jmeter-3.1.4/", "0"});
            Object tgzResult = call("POST", "/api/v1/engine-packs", null, null, fields,
                    pack("x.tgz", tgz));
            assertEquals(0, codeOf(tgzResult), ".tgz 属 tgz 一族，应接受：" + messageOf(tgzResult));
        } finally {
            db.execute("update engine_registry set pack_detect = null");
        }

        db.execute("update engine_registry set pack_detect = ? where domain_code = 'PERF' and code = 'jmeter'",
                Arrays.asList("{\"archive\":\"weird\",\"versionFrom\":\"topdir\"}"));
        try {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("engineCode", "jmeter");
            Object result = call("POST", "/api/v1/engine-packs", null, null, fields,
                    pack("x.zip", zipOf("jmeter-4.0")));
            assertEquals(0, codeOf(result), "不认识的记号＝没写 archive → 回落通用全集：" + messageOf(result));
        } finally {
            db.execute("update engine_registry set pack_detect = null");
        }
    }

    // ── topEntriesOf 排障清单的兜底 ─────────────────────────────────────

    /** gzip 打不开 / 解压后不足 512 字节：识别回落文件名，「读不出」如实说明。 */
    @Test
    void unreadableTarGzFallsBackToFileNameAndSaysSo() throws Exception {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("engineCode", "jdk");
        // 不是 gzip：detectVersion 兜底「文件名去扩展名」，topEntriesOf 报「读不出」
        Object broken = call("POST", "/api/v1/engine-packs", null, null, fields,
                pack(".tar.gz", new byte[]{1, 2, 3, 4}));
        assertEquals(1001, codeOf(broken), "文件名去扩展名为空 → 识别失败");
        assertTrue(messageOf(broken).contains("读不出"), "排障信息要如实说明，实际：" + messageOf(broken));

        // 是 gzip 但内容不足一个 tar 头：同样兜底文件名（topLevelOfTarGz 的 read<512 早退）
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write("short".getBytes(StandardCharsets.UTF_8));
        }
        Object shortPack = call("POST", "/api/v1/engine-packs", null, null, fields,
                pack("jdk-9.9.9.tar.gz", out.toByteArray()));
        assertEquals(0, codeOf(shortPack), "不足一个 tar 头 → 回落文件名去扩展名");
        assertEquals("jdk-9.9.9", dataOf(shortPack).get("version"));
    }

    // ── 匿名令牌下载（本处理器自己的公开口） ────────────────────────────

    /** 凭令牌取回同一份字节（RawBytes 原样、按文件名推 MIME）；令牌不在 / 空 1004。 */
    @Test
    void anonymousTokenDownloadReturnsBytesAndRejectsUnknownToken() throws Exception {
        byte[] content = zipOf("apache-jmeter-6.0.0");
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("engineCode", "jmeter");
        Map<String, Object> created = dataOf(call("POST", "/api/v1/engine-packs", null, null, fields,
                pack("apache-jmeter-6.0.0.zip", content)));
        String token = String.valueOf(created.get("downloadToken"));

        String path = "/api/v1/public/engine-packs/" + token;
        Object raw = call("GET", path, Map.of("token", token), null, null, null);
        assertTrue(raw instanceof RawBytes, "匿名口必须回 RawBytes（不套 JSON 信封）");
        RawBytes bytes = (RawBytes) raw;
        assertEquals(200, bytes.status());
        assertEquals("application/zip", bytes.contentType());
        assertEquals(content.length, bytes.body().length, "字节数应与上传一致");

        assertEquals(1004, codeOf(call("GET", "/api/v1/public/engine-packs/" + "0".repeat(32),
                Map.of("token", "0".repeat(32)), null, null, null)), "令牌不在 1004");
        assertEquals(1004, codeOf(call("GET", "/api/v1/public/engine-packs/",
                Map.of("token", ""), null, null, null)), "空令牌 1004");
    }

    // ── 制品分类的两条来路（S-224 数据化裁定） ──────────────────────────

    /** artifact_category 里有 ENGINE → 分类从表里取（不写死）。 */
    @Test
    void artifactCategoryTakenFromCategoryTable() throws Exception {
        db.execute("insert into artifact_category (code, name, builtin, sort_order) values ('ENGINE', '压测引擎', 1, 0)");
        try {
            long id = upload(null, "jmeter", "apache-jmeter-7.0.0.zip", zipOf("apache-jmeter-7.0.0"));
            Map<String, Object> row = db.one(
                    "select a.category as category from engine_pack p join artifact a on a.id = p.artifact_id"
                            + " where p.id = ?", Arrays.asList(id));
            assertEquals("ENGINE", row.get("category"), "分类应来自 artifact_category 表");
        } finally {
            db.execute("delete from artifact_category");
        }
    }

    /** 目录 key 缺席（老版制品库目录）→ 读不到回落 ENGINE，上传不被堵死。 */
    @Test
    void artifactCategoryFallsBackWhenCatalogKeyMissing() throws Exception {
        db.execute("delete from artifact_category");
        SqlCatalog.removeSource("artifact");
        // 只留上传真正用到的两条 key：模拟「老版制品库目录没有 category.codes」
        SqlCatalog.loadText("artifact", "-- name: artifact.insert\n"
                + "insert into artifact (category, name, version, filename, store_key, size_bytes, mime,"
                + " sha256, description, uploader, download_token, create_time, is_deleted)\n"
                + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)\n"
                + "-- name: artifact.byId\n"
                + "select id, category, name, version, filename, store_key as \"storeKey\","
                + " size_bytes as \"sizeBytes\", mime, sha256, download_token as \"downloadToken\"\n"
                + "from artifact where id = ? and is_deleted = 0");
        try {
            long id = upload(null, "jmeter", "apache-jmeter-7.1.0.zip", zipOf("apache-jmeter-7.1.0"));
            Map<String, Object> row = db.one(
                    "select a.category as category from engine_pack p join artifact a on a.id = p.artifact_id"
                            + " where p.id = ?", Arrays.asList(id));
            assertEquals("ENGINE", row.get("category"), "目录读不到 → 回落 ENGINE");
        } finally {
            SqlCatalog.removeSource("artifact");
            SqlCatalog.loadText("artifact", artifactSql);
        }
    }

    // ── 方法分派边界 ────────────────────────────────────────────────────

    /** method 缺省当 GET（清单口）；GET + /download 结尾走下载口回原始字节。 */
    @Test
    void nullMethodTreatedAsGetAndDispatchByPath() throws Exception {
        upload(null, "jmeter", "apache-jmeter-5.1.0.zip", zipOf("apache-jmeter-5.1.0"));

        Object listed = new PerfEngineHandler().handle(ctx(null, "/api/v1/engine-packs",
                null, null, null, null));
        assertEquals(0, codeOf(listed));
        assertTrue(listOf(listed).size() >= 1, "method 缺省当 GET 清单");

        long id = upload(null, "jdk", "jdk-5.1.0.zip", zipOf("jdk-5.1.0"));
        Object downloaded = call("GET", "/api/v1/engine-packs/" + id + "/download",
                Map.of("id", String.valueOf(id)), null, null, null);
        assertTrue(downloaded instanceof RawBytes, "GET /download 回原始字节");
    }
}
