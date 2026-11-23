package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.RawResponse;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S-129「提示文本可配置」：{@link HintTextRoutes} 五处理器（22 册 §五）。
 *
 * <p>钉住验收断言（22 册 §七 A2/A3/A4/A6）：upsert 幂等（同键同语言二次保存 = 更新不重复行）/
 * 空串与超长 1001 拒绝 / DELETE 缺 locale 删全语言、带 locale 精确删 / 版本计数（写后 version 变化）/
 * bundle ETag（If-None-Match 命中回 304、未命中回覆盖包）/ 权限闸（list/PUT/DELETE/export 非管理员 403，
 * bundle 登录即可）/ 导出行与库一致。</p>
 *
 * <p>用<b>真 H2（MODE=MySQL）+ 内核 kernel.sql + V2 迁移脚本</b>（SystemRoutesDbCheckTests 同款：
 * 目录按源守卫加载，防「key 重复」的顺序依赖；DDL 从源文件执行，与生产同源）。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class HintTextRoutesTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.textOverride.list")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        assertTrue(SqlCatalog.keys().contains("kernel.textOverride.list"), "kernel 目录应含 kernel.textOverride.list");
        Path root = TestTemp.dir("hint-text-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("hinttext.db").toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // 与生产同一份迁移脚本（V2）：双方言同构在这里实测
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V2__sys_text_override.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshTable() {
        db.execute("delete from sys_text_override");
    }

    // ───────────────────────── 装置 ─────────────────────────

    /** 带管理员/普通用户身份的上下文（无路径变量、无请求体）。 */
    private ScriptContext context(String role) {
        return context(role, null, null);
    }

    private ScriptContext context(String role, String key, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        if (key != null) {
            request.pathVars = new LinkedHashMap<>();
            request.pathVars.put("key", key);
        }
        if (body != null) {
            request.body = new LinkedHashMap<>(body);
        }
        ctx.request = request;
        ctx.user = new LinkedHashMap<>();
        ctx.user.put("username", "tester");
        ctx.user.put("roles", role == null ? List.of() : List.of(role));
        return ctx;
    }

    private void put(String role, String key, String locale, String value) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (locale != null) {
            body.put("locale", locale);
        }
        body.put("value", value);
        HintTextRoutes.upsert(context(role, key, body));
    }

    private long rowCount() {
        return db.count("select count(*) from sys_text_override");
    }

    // ───────────────────────── upsert（A2）─────────────────────────

    @Test
    void upsertIsIdempotentPerKeyAndLocale() {
        put("ADMIN", "board.view", "zh-CN", "看板第一版");
        put("ADMIN", "board.view", "zh-CN", "看板第二版");
        assertEquals(1L, rowCount(), "同键同语言二次保存 = 更新，不重复建行");
        Map<String, Object> row = db.one("select text_value from sys_text_override where text_key = ?",
                List.of("board.view"));
        assertEquals("看板第二版", row.get("text_value"));
    }

    @Test
    void upsertKeepsLocalesAsSeparateRows() {
        put("ADMIN", "board.view", "zh-CN", "中文覆盖");
        put("ADMIN", "board.view", "en-US", "English override");
        assertEquals(2L, rowCount(), "键×语言一行（locale 列一次到位）");
    }

    @Test
    void upsertDefaultsLocaleToZhCN() {
        put("ADMIN", "board.view", null, "缺语言默认 zh-CN");
        Map<String, Object> row = db.one("select locale from sys_text_override where text_key = ?",
                List.of("board.view"));
        assertEquals("zh-CN", row.get("locale"));
    }

    @Test
    void upsertRejectsBlankValue() {
        ApiException e = assertThrows(ApiException.class,
                () -> put("ADMIN", "board.view", "zh-CN", "  "));
        assertEquals(1001, e.getCode(), "空串禁存（恢复默认走 DELETE）");
        assertEquals(0L, rowCount());
    }

    @Test
    void upsertRejectsOverLength() {
        ApiException e = assertThrows(ApiException.class,
                () -> put("ADMIN", "board.view", "zh-CN", "长".repeat(5001)));
        assertEquals(1001, e.getCode(), "超 5000 字拒绝");
    }

    @Test
    void upsertAcceptsExactlyMaxLength() {
        put("ADMIN", "board.view", "zh-CN", "字".repeat(5000));
        assertEquals(1L, rowCount());
    }

    // ───────────────────────── delete（A2）─────────────────────────

    @Test
    void deleteWithLocaleRemovesOnlyThatLocale() {
        put("ADMIN", "board.view", "zh-CN", "中文覆盖");
        put("ADMIN", "board.view", "en-US", "English override");
        ScriptContext ctx = context("ADMIN", "board.view", null);
        ctx.request.params = new LinkedHashMap<>();
        ctx.request.params.put("locale", "zh-CN");
        Map<String, Object> payload = dataOf(HintTextRoutes.deleteByKey(ctx));
        assertEquals(1, ((Number) payload.get("deleted")).intValue());
        assertEquals(1L, rowCount(), "带 locale 精确删，其余语言保留");
    }

    @Test
    void deleteWithoutLocaleRemovesAllLocales() {
        put("ADMIN", "board.view", "zh-CN", "中文覆盖");
        put("ADMIN", "board.view", "en-US", "English override");
        Map<String, Object> payload = dataOf(HintTextRoutes.deleteByKey(context("ADMIN", "board.view", null)));
        assertEquals(2, ((Number) payload.get("deleted")).intValue(), "缺 locale = 删该键全部语言");
        assertEquals(0L, rowCount());
    }

    @Test
    void deleteMissingKeyReportsZero() {
        Map<String, Object> payload = dataOf(HintTextRoutes.deleteByKey(context("ADMIN", "no.such.key", null)));
        assertEquals(0, ((Number) payload.get("deleted")).intValue());
    }

    // ───────────────────────── 版本与 bundle（A3）─────────────────────────

    @Test
    void versionChangesAfterWrite() {
        String before = HintTextRoutes.versionOf(context("ADMIN"));
        assertTrue(before.startsWith("0@"), "空表版本 = 0@…（count 段为 0）");
        put("ADMIN", "board.view", "zh-CN", "看板覆盖");
        String after = HintTextRoutes.versionOf(context("ADMIN"));
        assertTrue(after.startsWith("1@"), "写后 count 段变 1");
        assertNotEquals(before, after, "写后 version 必须变化");
    }

    @Test
    void bundleGroupsOverridesByKeyThenLocale() {
        put("ADMIN", "board.view", "zh-CN", "中文覆盖");
        put("ADMIN", "board.view", "en-US", "English override");
        put("ADMIN", "ops.pipelines", "zh-CN", "编排覆盖");
        Map<String, Object> payload = dataOf(HintTextRoutes.bundle(context("VIEWER")));
        Map<String, Object> overrides = asMap(payload.get("overrides"));
        Map<String, Object> board = asMap(overrides.get("board.view"));
        assertEquals("中文覆盖", board.get("zh-CN"));
        assertEquals("English override", board.get("en-US"));
        assertTrue(String.valueOf(payload.get("version")).startsWith("3@"), "version.count = 行数");
    }

    @Test
    void bundleEtagHitReturns304() {
        put("ADMIN", "board.view", "zh-CN", "看板覆盖");
        String version = HintTextRoutes.versionOf(context("ADMIN"));
        ScriptContext ctx = context("VIEWER");
        ctx.request.headers.put("if-none-match", version);
        Object result = HintTextRoutes.bundle(ctx);
        assertTrue(result instanceof RawResponse, "命中 If-None-Match 回 RawResponse（304 无正文）");
        assertEquals(304, ((RawResponse) result).status());
    }

    @Test
    void bundleEtagMissReturnsFreshBundle() {
        put("ADMIN", "board.view", "zh-CN", "看板覆盖");
        ScriptContext ctx = context("VIEWER");
        ctx.request.headers.put("if-none-match", "0@");
        Map<String, Object> payload = dataOf(HintTextRoutes.bundle(ctx));
        assertFalse(payload.isEmpty(), "版本不匹配时回完整覆盖包");
        assertTrue(payload.containsKey("version"));
    }

    @Test
    void bundleEmptyTableStillAnswers() {
        Map<String, Object> payload = dataOf(HintTextRoutes.bundle(context("VIEWER")));
        assertTrue(String.valueOf(payload.get("version")).startsWith("0@"));
        assertTrue(asMap(payload.get("overrides")).isEmpty());
    }

    // ───────────────────────── 权限与导出（A4/A6）─────────────────────────

    @Test
    void listRequiresAdmin() {
        ApiException e = assertThrows(ApiException.class, () -> HintTextRoutes.list(context("VIEWER")));
        assertEquals(403, e.getHttpStatus());
    }

    @Test
    void upsertRequiresAdmin() {
        ApiException e = assertThrows(ApiException.class,
                () -> put("VIEWER", "board.view", "zh-CN", "越权覆盖"));
        assertEquals(403, e.getHttpStatus());
        assertEquals(0L, rowCount(), "被拒的写不能落行");
    }

    @Test
    void deleteRequiresAdmin() {
        ApiException e = assertThrows(ApiException.class,
                () -> HintTextRoutes.deleteByKey(context("VIEWER", "board.view", null)));
        assertEquals(403, e.getHttpStatus());
    }

    @Test
    void exportRequiresAdmin() {
        ApiException e = assertThrows(ApiException.class, () -> HintTextRoutes.exportRows(context("VIEWER")));
        assertEquals(403, e.getHttpStatus());
    }

    @Test
    void bundleReadableByNonAdmin() {
        put("ADMIN", "board.view", "zh-CN", "看板覆盖");
        Map<String, Object> payload = dataOf(HintTextRoutes.bundle(context("VIEWER")));
        assertTrue(payload.containsKey("overrides"), "bundle 登录即可（不要求管理员）");
    }

    @Test
    void exportContainsAllRowsAndTimestamp() {
        put("ADMIN", "board.view", "zh-CN", "看板覆盖");
        put("ADMIN", "ops.pipelines", "zh-CN", "编排覆盖");
        Map<String, Object> payload = dataOf(HintTextRoutes.exportRows(context("ADMIN")));
        List<Map<String, Object>> rows = asRows(payload.get("rows"));
        assertEquals(2, rows.size(), "导出行数与库一致");
        for (Map<String, Object> row : rows) {
            assertTrue(row.containsKey("key"));
            assertTrue(row.containsKey("locale"));
            assertTrue(row.containsKey("value"));
            assertTrue(row.containsKey("updatedBy"));
            assertTrue(row.containsKey("updatedAt"));
        }
        assertFalse(String.valueOf(payload.get("exportedAt")).isBlank());
    }

    @Test
    void listReturnsRowShape() {
        put("ADMIN", "board.view", "zh-CN", "看板覆盖");
        Map<String, Object> payload = dataOf(HintTextRoutes.list(context("ADMIN")));
        List<Map<String, Object>> items = asRows(payload.get("items"));
        assertEquals(1, items.size());
        Map<String, Object> row = items.get(0);
        assertEquals("board.view", row.get("key"));
        assertEquals("zh-CN", row.get("locale"));
        assertEquals("看板覆盖", row.get("value"));
        assertEquals("tester", row.get("updatedBy"), "updated_by 记最后修改人");
    }

    // ───────────────────────── 断言小工具 ─────────────────────────

    /** 处理器回的是统一信封（ctx.ok）——取 data 段断言。 */
    private static Map<String, Object> dataOf(Object envelope) {
        return asMap(asMap(envelope).get("data"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        assertTrue(value instanceof Map, "应为 Map：" + value);
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asRows(Object value) {
        assertTrue(value instanceof List, "应为 List：" + value);
        return (List<Map<String, Object>>) value;
    }
}
