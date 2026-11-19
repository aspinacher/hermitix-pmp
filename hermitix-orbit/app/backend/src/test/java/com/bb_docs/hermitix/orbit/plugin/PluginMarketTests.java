package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.router.Router;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件市场 {@link PluginMarket}（H-17）：从**远程仓库**拉索引、标注本机安装状态、一键安装。
 *
 * <p>为什么值得单测：这个类的失败形态全是**「用户配错或仓库出问题」**——地址没配、index.json
 * 拉不到、条目缺 download、sha256 不符。这些必须在点「安装」时**当场说清楚是哪一条**，
 * 而不是等到热加载时以一个空指针或「读不到插件包失败」收场（那种报错指向的是平台，不是配置）。</p>
 *
 * <p>形态：本机起真 {@link HttpServer}（端口 0＝随机）当**假仓库**，索引与下载字节都从它取——
 * 真 HTTP 往返（含非 2xx、连接不上），不替它身。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class PluginMarketTests {

    private static Database database;
    private static final ObjectMapper JSON = new ObjectMapper();

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText(SqlCatalog.KERNEL_SOURCE, Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("plugin-market-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("market.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    private HttpServer server;
    private int port;

    /**
     * 起一个假仓库（随机端口）。
     *
     * <p>收 {@code 路径 → 响应}：{@code byte[]} 即 200，{@link Stub} 则连状态码一起定。
     * 用 {@code Map<String,Object>} 而不是 {@code Map<String,Stub>}：混型 value 下
     * {@code Map.of} 推不出目标型，逐条 put 最稳。</p>
     */
    private void serve(String path, Object body) throws IOException {
        Map<String, Stub> stubs = new LinkedHashMap<>();
        stubs.put(path, body instanceof Stub stub ? stub : ok((byte[]) body));
        open(stubs);
    }

    private void serve(Stub index) throws IOException {
        Map<String, Stub> stubs = new LinkedHashMap<>();
        stubs.put("/index.json", index);
        open(stubs);
    }

    /** 索引 + 一份下载内容（按 {@code download} 字段原样请求）。 */
    private void serve(Stub index, Stub download) throws IOException {
        Map<String, Stub> stubs = new LinkedHashMap<>();
        stubs.put("/index.json", index);
        stubs.put("/demo.zip", download);
        stubs.put("/demo-plugin.jar", download);
        open(stubs);
    }

    private void open(Map<String, Stub> stubs) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/", exchange -> {
            Stub stub = stubs.get(exchange.getRequestURI().getPath());
            if (stub == null) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            byte[] body = stub.body();
            exchange.sendResponseHeaders(stub.status(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private String base() {
        return "http://127.0.0.1:" + port;
    }

    // ── 未配置市场 ────────────────────────────────────────────────────

    @Test
    void unconfiguredMarketListsNothingAndRefusesInstall(@TempDir Path root) {
        PluginMarket market = fixture(root, null).market();

        assertTrue(market.list().isEmpty(), "没配市场地址 → 空表（不是抛错，广场要能打开）");
        assertEquals(1001, code(() -> market.install("ops")), "安装必须报「未配置插件市场地址」");
    }

    @Test
    void blankMarketUrlCountsAsUnconfigured(@TempDir Path root) {
        PluginMarket market = fixture(root, "   ").market();

        assertTrue(market.list().isEmpty(), "空白地址等同未配置");
    }

    // ── 列表：安装状态标注 ────────────────────────────────────────────

    @Test
    void listMarksWhatIsAlreadyInstalled(@TempDir Path root) throws Exception {
        serve(index("id", "ops", "name", "运维中心", NEXT, "id", "ghost", "name", "未装"));
        Fixture fixture = fixture(root, base() + "/");
        installLocal(fixture.registry(), "ops", "1.0");

        List<Map<String, Object>> rows = fixture.market().list();

        assertEquals(2, rows.size());
        assertEquals(Boolean.TRUE, byId(rows, "ops").get("installed"));
        assertEquals("1.0", byId(rows, "ops").get("installedVersion"));
        assertEquals(Boolean.FALSE, byId(rows, "ghost").get("installed"));
        assertNull(byId(rows, "ghost").get("installedVersion"), "没装就没有版本");
        assertEquals("运维中心", byId(rows, "ops").get("name"), "索引字段原样透传");
    }

    @Test
    void listKeepsIndexOrderAndToleratesJunkEntries(@TempDir Path root) throws Exception {
        serve(index("id", "b", BAD_ENTRY, "id", "a"));
        PluginMarket market = fixture(root, base()).market();

        List<Map<String, Object>> rows = market.list();

        assertEquals(2, rows.size(), "非 map 的条目跳过，不炸");
        assertEquals("b", rows.get(0).get("id"), "按索引原顺序，不重排");
    }

    // ── 安装：四条拒绝路径 ────────────────────────────────────────────

    @Test
    void blankInstallIdIsRejected(@TempDir Path root) throws Exception {
        serve(index("id", "ops"));
        PluginMarket market = fixture(root, base()).market();

        assertEquals(1001, code(() -> market.install(null)), "空 id");
        assertEquals(1001, code(() -> market.install("   ")), "空白 id");
    }

    @Test
    void unknownIdIsRejectedWithTheName(@TempDir Path root) throws Exception {
        serve(index("id", "ops"));
        PluginMarket market = fixture(root, base()).market();

        ApiException ex = assertThrows(ApiException.class, () -> market.install("nope"));

        assertEquals(1001, ex.getCode());
        assertTrue(ex.getMessage().contains("市场里没有插件") && ex.getMessage().contains("nope"),
                "要说清市场里没有哪个：" + ex.getMessage());
    }

    @Test
    void entryWithoutDownloadIsRejected(@TempDir Path root) throws Exception {
        serve(index("id", "ops"));
        PluginMarket market = fixture(root, base()).market();

        ApiException ex = assertThrows(ApiException.class, () -> market.install("ops"));

        assertEquals(1001, ex.getCode());
        assertTrue(ex.getMessage().contains("市场条目缺少 download") && ex.getMessage().contains("ops"),
                "要说清是哪个条目缺 download：" + ex.getMessage());
    }

    @Test
    void checksumMismatchIsRejectedBeforeAnythingIsInstalled(@TempDir Path root) throws Exception {
        serve(index("id", "demo", "download", "demo.zip",
                        "sha256", "00" + "11".repeat(31)),
                ok(demoPackage()));
        PluginMarket market = fixture(root, base()).market();

        ApiException ex = assertThrows(ApiException.class, () -> market.install("demo"));

        assertEquals(1001, ex.getCode(), "sha256 不符必须拒");
        assertTrue(ex.getMessage().contains("sha256 不符") && ex.getMessage().contains("demo"),
                "校验失败要说清是 sha256 不符、是哪个插件：" + ex.getMessage());
        assertFalse(new File(root.toFile(), "demo.zip").exists(), "拒了就不该落盘");
    }

    @Test
    void checksumMatchIsCaseInsensitive(@TempDir Path root) throws Exception {
        byte[] payload = demoPackage();
        serve(index("id", "demo", "download", "demo.zip",
                        "sha256", sha256(payload).toUpperCase(Locale.ROOT)),
                ok(payload));
        PluginMarket market = fixture(root, base()).market();

        Map<String, Object> result = market.install("demo");

        assertEquals("demo", result.get("id"), "大写 sha256 也算对（equalsIgnoreCase）");
        assertEquals("1.2", result.get("version"));
    }

    @Test
    void blankChecksumSkipsVerification(@TempDir Path root) throws Exception {
        serve(index("id", "demo", "download", "demo.zip", "sha256", "  "),
                ok(demoPackage()));
        PluginMarket market = fixture(root, base()).market();

        assertEquals("demo", market.install("demo").get("id"), "空白 sha256＝不校验，不挡住可选字段的条目");
    }

    // ── 索引与请求本身出问题 ─────────────────────────────────────────

    @Test
    void unreadableIndexIsReportedAsIndexFailure(@TempDir Path root) throws Exception {
        serve("/index.json", new Stub(500, "boom".getBytes(StandardCharsets.UTF_8)));
        PluginMarket market = fixture(root, base()).market();

        ApiException ex = assertThrows(ApiException.class, market::list);

        assertEquals(1001, ex.getCode());
        assertTrue(ex.getMessage().contains("市场请求失败") && ex.getMessage().contains("index.json"),
                "要说清是哪一段请求失败：" + ex.getMessage());
    }

    @Test
    void brokenIndexJsonIsReportedAsParseFailure(@TempDir Path root) throws Exception {
        serve("/index.json", ok("not json at all".getBytes(StandardCharsets.UTF_8)));
        PluginMarket market = fixture(root, base()).market();

        ApiException ex = assertThrows(ApiException.class, market::list);

        assertEquals(1001, ex.getCode());
        assertTrue(ex.getMessage().contains("解析市场索引失败"), "解析失败要单独说，别混成请求失败：" + ex.getMessage());
    }

    @Test
    void indexWithoutPluginsArrayIsTreatedAsEmpty(@TempDir Path root) throws Exception {
        serve("/index.json", ok(JSON.writeValueAsString(Map.of("somethingElse", "x"))
                .getBytes(StandardCharsets.UTF_8)));
        PluginMarket market = fixture(root, base()).market();

        assertTrue(market.list().isEmpty(), "索引没有 plugins 数组 → 空表，不炸");
    }

    @Test
    void unreachableMarketFailsReadablyOnBothSides(@TempDir Path root) throws Exception {
        // 起一个服务器立刻停掉，端口上没人应答 → 连不上
        HttpServer dead = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int deadPort = dead.getAddress().getPort();
        dead.stop(0);
        PluginMarket market = fixture(root, "http://127.0.0.1:" + deadPort).market();

        ApiException fromList = assertThrows(ApiException.class, market::list);
        ApiException fromInstall = assertThrows(ApiException.class, () -> market.install("ops"));

        assertEquals(1001, fromList.getCode());
        assertEquals(1001, fromInstall.getCode());
        assertTrue(fromList.getMessage().contains("市场请求出错"), "连不上要说清是市场请求：" + fromList.getMessage());
    }

    @Test
    void failingDownloadReportsHttpStatusAndUrl(@TempDir Path root) throws Exception {
        serve(index("id", "demo", "download", "demo.zip"),
                new Stub(503, "unavailable".getBytes(StandardCharsets.UTF_8)));
        PluginMarket market = fixture(root, base()).market();

        ApiException ex = assertThrows(ApiException.class, () -> market.install("demo"));

        assertEquals(1001, ex.getCode());
        assertTrue(ex.getMessage().contains("503") && ex.getMessage().contains("demo.zip"),
                "下载失败要说清状态码与实际 URL：" + ex.getMessage());
    }

    @Test
    void absoluteDownloadUrlIsUsedAsIs(@TempDir Path root) throws Exception {
        // 下载地址给绝对 URL：不能被拼成 base + 绝对地址（那必然拉不到）
        HttpServer other = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int otherPort = other.getAddress().getPort();
        other.createContext("/", exchange -> {
            byte[] body = demoPackage();            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        other.start();
        try {
            serve(index("id", "demo",
                    "download", "http://127.0.0.1:" + otherPort + "/remote.zip"));
            PluginMarket market = fixture(root, base()).market();

            assertEquals("demo", market.install("demo").get("id"), "绝对 URL 原样用，不去拼 base");
        } finally {
            other.stop(0);
        }
    }

    @Test
    void trailingSlashesInBaseAreCollapsed(@TempDir Path root) throws Exception {
        serve(index("id", "demo", "download", "demo.zip"), ok(demoPackage()));
        PluginMarket market = fixture(root, base() + "///").market();

        assertEquals("demo", market.install("demo").get("id"), "尾斜杠要去掉，否则拼出 // 让仓库 404");
    }

    @Test
    void downloadFilenameDecidesTheStoredExtension(@TempDir Path root) throws Exception {
        // 走安装链的 fileName 形参就是 download 字段——jar 包必须按 .jar 落盘（见 PluginInstaller）
        serve(index("id", "demo", "download", "demo-plugin.jar"), ok(demoPackage()));
        PluginMarket market = fixture(root, base()).market();

        market.install("demo");

        assertTrue(new File(root.toFile(), "demo.jar").isFile(), "原文件名是 .jar → 按 .jar 落盘");
    }

    // ── 夹具 ────────────────────────────────────────────────────────

    private record Stub(int status, byte[] body) {
    }

    private static Stub ok(byte[] body) {
        return new Stub(200, body);
    }

    /** 索引里的**坏条目**标记（不是 map，市场侧要能跳过它）。 */
    private static final Object BAD_ENTRY = new Object();

    /** 索引里的**分条目**标记（后面的键值对属于下一条目）。 */
    private static final Object NEXT = new Object();

    /**
     * 索引响应：{@code {"plugins": [条目...]}}，每条目 = 一串 {@code 键, 值} 对。
     *
     * <p>为什么不是 {@code index(Map.of(...), Map.of(...))}：一条目常有三四对（id / download /
     * sha256），那样写每处都要包一层 map，读起来还看不出哪几对属于同一条目。
     * 这里按「键, 值」顺序铺开；遇 {@link #NEXT} 即**开一条新条目**，
     * 遇 {@link #BAD_ENTRY} 即插入一条**非 map 的坏条目**。</p>
     */
    private static Stub index(Object... fields) {
        List<Object> plugins = new ArrayList<>();
        Map<String, String> current = null;
        int i = 0;
        while (i < fields.length) {
            if (fields[i] == NEXT || fields[i] == BAD_ENTRY) {
                plugins.add(fields[i] == BAD_ENTRY ? "not-a-map" : new LinkedHashMap<String, String>());
                current = fields[i] == BAD_ENTRY ? null : (Map<String, String>) plugins.get(plugins.size() - 1);
                i++;
                continue;
            }
            String key = String.valueOf(fields[i]);
            if (i + 1 >= fields.length || !(fields[i + 1] instanceof String value)) {
                throw new IllegalArgumentException("索引字段必须是「键, 值」对，键 " + key + " 没有值");
            }
            if (current == null) {
                current = new LinkedHashMap<>();
                plugins.add(current);
            }
            current.put(key, value);
            i += 2;
        }
        return ok(JSON.writeValueAsString(Map.of("plugins", (Object) plugins))
                .getBytes(StandardCharsets.UTF_8));
    }

    private record Fixture(PluginMarket market, PluginRegistry registry) {
    }

    private static Fixture fixture(Path pluginRoot, String url) {
        PluginRegistry registry = new PluginRegistry(new SystemConfigStore(database), new MenuConfigStore(database), true);
        Router router = new Router();
        PluginRuntime runtime = new PluginRuntime(router, database, new PluginLoader(new ObjectMapper()),
                registry, "sqlite", pluginRoot.toFile());
        PluginInstaller installer = new PluginInstaller(runtime, registry, new ObjectMapper(), pluginRoot.toFile(), null);
        PluginMarket market = new PluginMarket(installer, registry, new SystemConfigStore(database));
        setMarketUrl(url);
        return new Fixture(market, registry);
    }

    /**
     * 写入（或清掉）市场地址。
     *
     * <p>走 {@link SystemConfigStore#put(String, String)} 的 upsert：全类共用同一个测试库，
     * 而 sys_config.config_key 是主键——直接 insert 会在第二个测试就撞唯一键
     * （SQLITE_CONSTRAINT_PRIMARYKEY）。置空即删该键（等同未配置）。</p>
     */
    private static void setMarketUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            database.execute("delete from sys_config where config_key = ?", List.of("plugin.market.url"));
            return;
        }
        new SystemConfigStore(database).put("plugin.market.url", url);
    }

    /** 让 registry 认为某插件已装（list 的 installed 标注读的是 {@code registry.list()}）。 */
    private void installLocal(PluginRegistry registry, String id, String version) {
        PluginLoader.LoadedPlugin plugin = new PluginLoader.LoadedPlugin();
        PluginManifest manifest = new PluginManifest();
        manifest.id = id;
        manifest.version = version;
        plugin.manifest = manifest;
        registry.register(plugin);
    }

    private static Map<String, Object> byId(List<Map<String, Object>> rows, String id) {
        return rows.stream().filter(row -> id.equals(row.get("id"))).findFirst().orElseThrow();
    }

    private static String sha256(byte[] payload) {
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(payload)) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    /** 与 {@code PluginInstallerTests} 同形的演示插件包（真 zip：只一份 plugin.json）。 */
    private static byte[] demoPackage() {
        try (var out = new java.io.ByteArrayOutputStream();
             var zip = new java.util.zip.ZipOutputStream(out, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("plugin.json"));
            zip.write(JSON.writeValueAsString(Map.of(
                    "id", "demo", "name", "演示", "version", "1.2")).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.finish();
            return out.toByteArray();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private static int code(Runnable call) {
        try {
            call.run();
            return 0;
        } catch (ApiException ex) {
            return ex.getCode();
        }
    }
}
