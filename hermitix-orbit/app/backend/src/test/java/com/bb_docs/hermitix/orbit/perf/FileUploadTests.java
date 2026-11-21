package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.MultiPartForm;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 场景文件上传（{@link FileUpload}）的**处理器层**用例：真 SQLite + 真 SQL 目录 + 真本地 FileStore，
 * 直接调用 handler。覆盖类型/后缀校验、同名冲突与覆盖、JMX 记脚本版本、参数化压缩包解包
 * （跳过非 .csv/.txt、空包、同名冲突、条目数上限、坏包）。
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class FileUploadTests {

    private static final long PROJECT = 3L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 88L;

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scenarioFile.insert")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("file-upload-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("upload.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        files = new LocalFileStore(root.resolve("uploads").toString());
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void cleanTables() {
        db.execute("delete from perf_scenario_file");
        db.execute("delete from perf_script_version");
    }

    // ── 类型 / 后缀 / 缺件 ──────────────────────────────────────────────

    @Test
    void missingFileAndBadKindAndBadExtensionAreRejected() {
        // 没有 file 字段 → 1001
        assertEquals(1001, code(call("JMX", null, null, null, "alice")), "缺 file 字段应被拒");

        // kind 非法 → 1001
        assertEquals(1001, code(call("BOGUS", "x.csv", bytes("a"), null, "alice")), "未知 kind 应被拒");

        // 后缀与类型不符（把 .csv 当 JMX）→ 1001
        assertEquals(1001, code(call("JMX", "data.csv", bytes("a"), null, "alice")), "后缀不符应被拒");
    }

    @Test
    void hostsKindAcceptsAnyFilenameEvenWithoutUser() {
        // HOSTS 不校验后缀；creator 为空（无当前用户）时插入 null
        Map<String, Object> data = data(call("HOSTS", "hosts", bytes("127.0.0.1 local"), null, null));
        assertEquals("HOSTS", data.get("kind"));
        assertEquals("hosts", data.get("filename"));

        Map<String, Object> row = db.one("select kind, filename, creator, size from perf_scenario_file", List.of());
        assertEquals("HOSTS", row.get("kind"));
        assertEquals(bytes("127.0.0.1 local").length, ((Number) row.get("size")).intValue());
        assertNull(row.get("creator"), "无当前用户时 creator 不编造");
    }

    // ── JMX：记一版脚本版本 ─────────────────────────────────────────────

    @Test
    void jmxUploadAlsoAppendsScriptVersion() {
        call("JMX", "pay.jmx", bytes("<xml/>"), null, "alice");
        call("JMX", "pay2.jmx", bytes("<xml2/>"), null, "alice");

        List<Map<String, Object>> versions = db.list(
                "select version, filename, note from perf_script_version where scenario_id = ? order by version",
                List.of(SCENARIO));
        assertEquals(2, versions.size(), "每次上传 JMX 追加一版：" + versions);
        assertEquals(1, ((Number) versions.get(0).get("version")).intValue());
        assertEquals("pay.jmx", versions.get(0).get("filename"));
        assertEquals("上传", versions.get(0).get("note"));
        assertEquals(2, ((Number) versions.get(1).get("version")).intValue(), "版本号递增");
    }

    @Test
    void nonJmxUploadDoesNotTouchVersions() {
        call("DATA", "users.csv", bytes("id,name"), null, "alice");
        assertEquals(0, count("select count(*) as c from perf_script_version"), "非 JMX 不记脚本版本");
    }

    // ── 同名冲突与覆盖 ──────────────────────────────────────────────────

    @Test
    void duplicateWithoutOverwriteReturns1005ThenOverwriteReplaces() throws IOException {
        assertEquals(0, code(call("DATA", "users.csv", bytes("v1"), null, "alice")));
        // 同名且未带 overwrite → 1005
        assertEquals(1005, code(call("DATA", "users.csv", bytes("v2"), null, "alice")), "同名未确认覆盖应被拒");

        // 确认覆盖 → 成功，且旧记录被删、列表只剩一条，落盘内容换新
        assertEquals(0, code(call("DATA", "users.csv", bytes("v2"), "true", "alice")));
        assertEquals(1, count("select count(*) as c from perf_scenario_file"), "覆盖后不该留两条");
        assertEquals("v2", contentOfFirstDataRow());
    }

    // ── 参数化压缩包 ────────────────────────────────────────────────────

    @Test
    void dataZipExtractsCsvAndTxtAndSkipsOthers() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("dir/", new byte[0]);
        entries.put("a.csv", bytes("A"));
        entries.put("sub/b.txt", bytes("BB"));
        entries.put("c.jmx", bytes("skip-me"));
        byte[] archive = zip(entries);

        Map<String, Object> data = data(call("DATA", "bundle.zip", archive, null, "alice"));
        assertEquals("DATA", data.get("kind"));
        @SuppressWarnings("unchecked")
        List<String> names = (List<String>) data.get("files");
        assertEquals(List.of("a.csv", "b.txt"), names, "只取 .csv/.txt，且用去目录的相对名：" + names);
        assertEquals(1, ((Number) data.get("skipped")).intValue(), "c.jmx 被跳过（目录不计）：" + data);
        assertEquals(2, count("select count(*) as c from perf_scenario_file"));
        assertEquals("DATA", db.one("select kind from perf_scenario_file limit 1", List.of()).get("kind"));
    }

    @Test
    void dataZipWithNoUsableEntriesReturns1001() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("readme.md", bytes("nope"));
        entries.put("script.jmx", bytes("nope"));
        assertEquals(1001, code(call("DATA", "bundle.zip", zip(entries), null, "alice")));
    }

    @Test
    void dataZipConflictsReturn1005ThenOverwriteReplaces() throws IOException {
        // 先放一条同名参数化文件
        assertEquals(0, code(call("DATA", "a.csv", bytes("old"), null, "alice")));

        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("a.csv", bytes("new"));
        entries.put("b.csv", bytes("new"));
        byte[] archive = zip(entries);

        // 包内有同名且未确认覆盖 → 1005，且不改动已有数据
        assertEquals(1005, code(call("DATA", "bundle.zip", archive, null, "alice")));
        assertEquals(1, count("select count(*) as c from perf_scenario_file"));

        // 确认覆盖 → 成功，a.csv 覆盖、b.csv 新增，共两条
        assertEquals(0, code(call("DATA", "bundle.zip", archive, "1", "alice")));
        assertEquals(2, count("select count(*) as c from perf_scenario_file"), "覆盖后 a 不重复、b 新增");
    }

    @Test
    void dataZipTooManyEntriesIsRejected() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (int i = 0; i <= 500; i++) {
            entries.put("f" + i + ".csv", bytes("x"));
        }
        int result = code(call("DATA", "huge.zip", zip(entries), null, "alice"));
        assertEquals(1001, result, "超过条目上限应被拒（防 zip 炸弹）");
        assertEquals(0, count("select count(*) as c from perf_scenario_file"), "拒绝后不落任何行");
    }

    @Test
    void corruptZipReturns1001() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("big.csv", randomBytes(6000));
        byte[] archive = zip(entries);
        // 截掉尾部：本地头能读出来，但数据流在读完前就断了 → IOException 兜底
        byte[] truncated = Arrays.copyOf(archive, archive.length - 100);

        assertEquals(1001, code(call("DATA", "broken.zip", truncated, null, "alice")),
                "坏包应走 IOException 兜底，而非崩请求");
        assertEquals(0, count("select count(*) as c from perf_scenario_file"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static ScriptContext ctx(String username) {
        ScriptContext context = new ScriptContext(db, files);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        if (username != null) {
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("username", username);
            context.user = user;
        }
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>(Map.of("id", String.valueOf(SCENARIO)));
        context.request = request;
        return context;
    }

    /** 走一次上传：装好 multipart 字段后直接调用处理器。 */
    private static Object call(String kind, String filename, byte[] content, String overwrite, String username) {
        ScriptContext context = ctx(username);
        context.request.fields.put("kind", kind);
        if (overwrite != null) {
            context.request.fields.put("overwrite", overwrite);
        }
        if (filename != null) {
            context.request.files.put("file", new MultiPartForm.UploadedFile("file", filename, content));
        }
        return new FileUpload().handle(context);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> envelope(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = envelope(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) envelope(raw).get("data");
    }

    private static int count(String sql) {
        return ((Number) db.one(sql, List.of()).get("c")).intValue();
    }

    /** 校验覆盖是否真的换了存储内容：读回首条 DATA 行的落盘字节。 */
    private static String contentOfFirstDataRow() throws IOException {
        Map<String, Object> row = db.one(
                "select stored_path from perf_scenario_file where kind = 'DATA' order by id limit 1", List.of());
        return new String(files.read((String) row.get("stored_path")), StandardCharsets.UTF_8);
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] randomBytes(int size) {
        byte[] data = new byte[size];
        new Random(42).nextBytes(data);
        return data;
    }

    /** 以「条目名 → 内容」打一个内存 zip（名以 `/` 结尾＝目录条目）。 */
    private static byte[] zip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
