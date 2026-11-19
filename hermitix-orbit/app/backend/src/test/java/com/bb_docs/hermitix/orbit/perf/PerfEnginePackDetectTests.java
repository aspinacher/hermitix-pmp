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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * pack_detect 规则消费（S-306 件③，39 册 §四）：真 SQLite + 真 SQL 目录 + 真处理器。
 *
 * <p>钉三件事（39 册 §九 件③ 验收）：① <b>规则解析</b>——archive 记号决定接受哪些压缩包形态，
 * 坏 JSON / 不完整规则视同未配置（回落通用识别，不堵死上传）；
 * ② <b>版本抽取</b>——versionFrom=topdir 保持现行为（顶级目录名原样），versionRegex 做后处理
 * （捕获组 1 抽语义版本）；③ <b>失败清单</b>——识别失败的报错带「包内顶级条目清单」（§七.2 裁决），
 * 用户能对着清单核对包形。</p>
 *
 * <p>jmeter / jdk 的种子规则（回填写入）不带 versionRegex——走的是本类的 topdir 分支，
 * 与改造前行为逐字节一致；无规则的引擎由 PerfEnginePackTests 钉住（通用识别）。</p>
 *
 * @author aspinacher
 * @since 2026-11-17
 */
class PerfEnginePackDetectTests {

    private static Database database;
    private static DataAccess db;
    private static com.bb_docs.hermitix.orbit.data.FileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("artifact.insert")) {
            SqlCatalog.loadText("artifact", Files.readString(
                    Path.of("app/plugins/artifact/sql/artifact.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("spec-performance.engine.pack.insert")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("perf-engine-pack-detect-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("detect.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/artifact/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        files = new com.bb_docs.hermitix.orbit.data.LocalFileStore(root.resolve("files").toString());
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
        // 制品上传限平台管理员（ctx.requireAdmin()）
        user.put("roles", List.of("ADMIN"));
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

    /** 种一条带 pack_detect 规则的引擎（domain=PERF；pack_detect 为 null 时＝无规则）。 */
    private static void seedEngine(String code, String packDetect) {
        db.execute("delete from engine_registry where domain_code = 'PERF' and code = ?", List.of(code));
        db.execute("insert into engine_registry (domain_code, code, name, kind, script_format,"
                + " language, extension, capabilities, pack_detect, is_deleted)"
                + " values ('PERF', ?, ?, ?, 'xml', 'plaintext', 'zip', '', ?, 0)",
                Arrays.asList(code, code, code, packDetect));
    }

    /** 造一个「包内顶级目录 topDir/」的最小 zip。 */
    private static byte[] zipWith(String topDir) throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(topDir + "/bin/run"));
            zip.write("#!/bin/sh\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(topDir + "/README"));
            zip.write("hi\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static Object upload(String engineCode, String filename, byte[] content) {
        return new PerfEngineHandler().handle(ctx("POST", "/api/v1/perf-engines", null,
                Map.of("engineCode", engineCode), pack(filename, content)));
    }

    private static int codeOf(Object envelope) {
        return ((Number) ((Map<?, ?>) envelope).get("code")).intValue();
    }

    private static String messageOf(Object envelope) {
        Object message = ((Map<?, ?>) envelope).get("message");
        return message == null ? "" : String.valueOf(message);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    /** ① 规则解析：archive 记号收紧接受面（只收 zip → tar.gz 被拒且点名 pack_detect）；坏 JSON 视同未配置。 */
    @Test
    void ruleArchiveGatesAcceptedExtensions() throws Exception {
        seedEngine("cfgjmeter", "{\"archive\":\"zip\",\"versionFrom\":\"topdir\"}");
        Object ok = upload("cfgjmeter", "apache-jmeter-5.6.3.zip", zipWith("apache-jmeter-5.6.3"));
        assertEquals(0, codeOf(ok), "规则接受的 zip 应上传成功：" + messageOf(ok));
        Object rejected = upload("cfgjmeter", "openjdk-17.0.2.tar.gz", zipWith("jdk-17.0.2"));
        assertEquals(1001, codeOf(rejected), "规则只收 zip → tar.gz 被拒");
        assertTrue(messageOf(rejected).contains("pack_detect"),
                "拒绝信息要点明规则来源：" + messageOf(rejected));

        // 坏 JSON → 视同未配置：通用识别照常（archive 全集 + 顶级目录名），上传不被堵死
        seedEngine("badjson", "{not-json");
        Object fallback = upload("badjson", "whatever-1.0.tar.gz", zipWith("whatever-1.0"));
        assertEquals(0, codeOf(fallback), "坏规则不能堵死上传（视同未配置）：" + messageOf(fallback));
        assertEquals("whatever-1.0", dataOf(fallback).get("version"));
    }

    /** ② 版本抽取：versionFrom=topdir 保持现行为；versionRegex 后处理抽语义版本（捕获组 1）。 */
    @Test
    void versionExtractionFromTopDirAndRegex() throws Exception {
        // topdir（jmeter/jdk 种子规则的现行为）：版本 = 包内顶级目录名
        seedEngine("topdir", "{\"archive\":\"zip|tar.gz\",\"versionFrom\":\"topdir\"}");
        Object byTop = upload("topdir", "apache-jmeter-9.9.9.zip", zipWith("apache-jmeter-9.9.9"));
        assertEquals(0, codeOf(byTop));
        assertEquals("apache-jmeter-9.9.9", dataOf(byTop).get("version"),
                "topdir 规则 = 现行为：版本名就是包内顶级目录名");

        // versionRegex 后处理：从目录名抽语义版本（捕获组 1）
        seedEngine("regexed", "{\"archive\":\"zip\",\"versionFrom\":\"topdir\","
                + "\"versionRegex\":\"(?i)(?:apache-)?jmeter-([\\\\d.]+)\"}");
        Object byRegex = upload("regexed", "apache-jmeter-5.6.3.zip", zipWith("apache-jmeter-5.6.3"));
        assertEquals(0, codeOf(byRegex));
        assertEquals("5.6.3", dataOf(byRegex).get("version"),
                "versionRegex 抽捕获组 1：5.6.3（从 apache-jmeter-5.6.3）");
    }

    /** ③ 失败清单：versionRegex 不匹配 / 包读不出时，报错带「包内顶级条目清单」（§七.2 裁决）。 */
    @Test
    void failureMessageListsTopEntries() throws Exception {
        // 规则正则不匹配顶级目录名 → 拒绝 + 清单里有真实目录名 + 明示规则
        seedEngine("strict", "{\"archive\":\"zip\",\"versionFrom\":\"topdir\","
                + "\"versionRegex\":\"nginx-([\\\\d.]+)\"}");
        Object mismatch = upload("strict", "apache-jmeter-5.6.3.zip", zipWith("apache-jmeter-5.6.3"));
        assertEquals(1001, codeOf(mismatch), "正则不匹配 → 识别失败（拒绝，不静默）");
        String message = messageOf(mismatch);
        assertTrue(message.contains("apache-jmeter-5.6.3"),
                "失败信息要带包内顶级条目清单：" + message);
        assertTrue(message.contains("versionRegex"), "失败信息要明示规则：" + message);

        // 包读不出顶级条目 + 文件名兜不出版本（只有扩展名）→ 清单如实说「读不出」
        seedEngine("plain", "{\"archive\":\"zip\",\"versionFrom\":\"topdir\"}");
        Object junk = upload("plain", ".zip", "这不是压缩包".getBytes(StandardCharsets.UTF_8));
        assertEquals(1001, codeOf(junk));
        assertTrue(messageOf(junk).contains("读不出"),
                "损坏包的清单要如实说读不出：" + messageOf(junk));
    }
}