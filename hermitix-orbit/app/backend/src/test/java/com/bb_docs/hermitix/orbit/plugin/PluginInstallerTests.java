package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.router.Router;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件包安装 / 卸载 {@link PluginInstaller}：真临时插件目录 + 真 zip 字节 + 真热加载。
 *
 * <p>钉的是「**坏包 / 坏 id 绝不进插件目录**」这条底线——清单缺 id、zip 解不开、id 带 `..` 或 `/`、
 * 想借安装接口删源码目录，全部当场拒（否则一次坏包会让平台下次启动起不来）；
 * 以及两种落盘形态（`.jar` / `.zip`）**只留一件**（同一 id 双产物会让热加载重复装载），
 * 卸载要**两种扩展名都认**、有依赖者时拦住。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class PluginInstallerTests {

    private static Database database;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText(SqlCatalog.KERNEL_SOURCE, Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("plugin-installer-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("install.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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

    // ── 坏包 / 坏 id 一律拒 ────────────────────────────────────────────

    @Test
    void rejectsEmptyOrOversizedPackage(@TempDir Path root) {
        Fixture fixture = fixture(root);

        assertEquals(1001, code(() -> fixture.installer().install(new byte[0], null)), "空包");
        assertEquals(1001, code(() -> fixture.installer()
                .install(new byte[(int) PluginInstaller.MAX_PACKAGE_BYTES + 1], null)), "超限包");
    }

    @Test
    void rejectsPackageThatIsNotAZip(@TempDir Path root) {
        Fixture fixture = fixture(root);

        assertEquals(1001, code(() -> fixture.installer().install("not a zip".getBytes(StandardCharsets.UTF_8), null)));
        assertFalse(new File(root.toFile(), "not-a-zip.zip").exists(), "坏包绝不落盘");
    }

    @Test
    void rejectsPackageWithoutPluginJson(@TempDir Path root) {
        Fixture fixture = fixture(root);

        byte[] packageBytes = zip(Map.of("readme.txt", "no manifest here"));

        assertEquals(1001, code(() -> fixture.installer().install(packageBytes, null)));
    }

    @Test
    void rejectsIllegalPluginId(@TempDir Path root) throws Exception {
        Fixture fixture = fixture(root);

        byte[] packageBytes = zip(Map.of("plugin.json", "{\"id\": \"../evil\"}"));

        assertEquals(1001, code(() -> fixture.installer().install(packageBytes, null)),
                "id 会被拼进路径，带越界字符必须拒");
        // 断言插件目录内**没有任何产物**（越界目标在目录之外，不查共享 TEMP 的固定文件名——
        // 那会被别的测试留下的残留文件污染，属断言自身缺陷）
        assertFalse(new File(root.toFile(), "evil.zip").exists(), "不许写到插件目录之外");
        try (var files = Files.list(root)) {
            assertFalse(files.anyMatch(p -> p.getFileName().toString().endsWith(".zip")),
                    "拒收后插件目录内不应留下任何 zip 产物");
        }
    }

    @Test
    void rejectsWhenIdExistsAsSourceDirectory(@TempDir Path root) throws Exception {
        Fixture fixture = fixture(root);
        Files.createDirectories(root.resolve("ops"));

        byte[] packageBytes = zip(Map.of("plugin.json", "{\"id\": \"ops\"}"));

        assertEquals(1001, code(() -> fixture.installer().install(packageBytes, null)),
                "源码目录形态不该被安装接口覆盖（那是删源码）");
    }

    // ── 安装 ───────────────────────────────────────────────────────────

    @Test
    void installsZipAndRegistersPluginAfterReload(@TempDir Path root) {
        Fixture fixture = fixture(root);

        Map<String, Object> result = fixture.installer().install(
                demoPackage(), null, "demo-plugin.zip");

        assertEquals("demo", result.get("id"));
        assertEquals("演示", result.get("name"));
        assertEquals("1.2", result.get("version"));
        assertEquals(Boolean.TRUE, result.get("reloaded"));
        assertTrue(new File(root.toFile(), "demo.zip").isFile(), "按 .zip 落盘");
        assertEquals("demo", fixture.registry().all().get(0).manifest.id, "热加载后已登记");
    }

    @Test
    void installsAsJarWhenOriginalNameSaysSo(@TempDir Path root) {
        Fixture fixture = fixture(root);

        fixture.installer().install(demoPackage(), null, "demo-plugin.jar");

        assertTrue(new File(root.toFile(), "demo.jar").isFile(), "Java 插件按原名落盘为 .jar");
        assertFalse(new File(root.toFile(), "demo.zip").exists(), "不留另一件同名产物");
    }

    @Test
    void reinstallingWithAnotherExtensionRemovesTheStaleOne(@TempDir Path root) {
        Fixture fixture = fixture(root);

        fixture.installer().install(demoPackage(), null, "demo.zip");
        fixture.installer().install(demoPackage(), null, "demo.jar");

        assertTrue(new File(root.toFile(), "demo.jar").isFile());
        assertFalse(new File(root.toFile(), "demo.zip").exists(),
                "换扩展名要清掉旧的那件，否则热加载重复装载（SQL key 撞车）");
    }

    // ── 卸载 ───────────────────────────────────────────────────────────

    @Test
    void uninstallRemovesPackageAndDeregisters(@TempDir Path root) {
        Fixture fixture = fixture(root);
        fixture.installer().install(demoPackage(), null, "demo.zip");

        Map<String, Object> result = fixture.installer().uninstall("demo");

        assertEquals("demo", result.get("id"));
        assertEquals(Boolean.TRUE, result.get("uninstalled"));
        assertFalse(new File(root.toFile(), "demo.zip").exists(), "包已删");
        assertTrue(fixture.registry().all().isEmpty(), "热加载后不再登记");
    }

    @Test
    void uninstallAcceptsJarPackagesToo(@TempDir Path root) {
        Fixture fixture = fixture(root);
        fixture.installer().install(demoPackage(), null, "demo.jar");

        assertDoesNotThrow(() -> fixture.installer().uninstall("demo"), "卸载要两种扩展名都认");
        assertFalse(new File(root.toFile(), "demo.jar").exists());
    }

    @Test
    void uninstallRefusesSourceDirectoryAndMissingPlugin(@TempDir Path root) throws Exception {
        Fixture fixture = fixture(root);
        Files.createDirectories(root.resolve("ops"));

        ApiException sourceDir = assertThrows(ApiException.class, () -> fixture.installer().uninstall("ops"));
        assertTrue(sourceDir.getMessage().contains("源码目录"), "提示要指出去源码里删");

        assertEquals(1004, code(() -> fixture.installer().uninstall("ghost")));
    }

    @Test
    void uninstallIsBlockedWhileOthersDependOnIt(@TempDir Path root) {
        Fixture fixture = fixture(root);
        fixture.installer().install(zip(Map.of("plugin.json", "{\"id\": \"base\"}")), null, "base.zip");
        fixture.installer().install(
                zip(Map.of("plugin.json", "{\"id\": \"child\", \"requires\": [\"base\"]}")), null, "child.zip");

        ApiException blocked = assertThrows(ApiException.class, () -> fixture.installer().uninstall("base"));

        assertTrue(blocked.getMessage().contains("有插件依赖"), "要指出是谁依赖它：" + blocked.getMessage());
        assertTrue(new File(root.toFile(), "base.zip").isFile(), "被拦下就不该删包");
    }

    // ── id 校验 ────────────────────────────────────────────────────────

    @Test
    void validateIdIsAStrictWhitelist() {
        assertDoesNotThrow(() -> PluginInstaller.validateId("ops"));
        assertDoesNotThrow(() -> PluginInstaller.validateId("a-b_1"));

        for (String bad : new String[]{"../x", "a/b", "a b", "a.b", "", null}) {
            assertEquals(1001, code(() -> PluginInstaller.validateId(bad)), "非法 id：" + bad);
        }
    }

    // ── 签名校验 / 清单解析 / 落盘异常 ──────────────────────────────────

    /**
     * 开了签名校验 → **没给签名**当场拒（不许「没签名也放行」）。
     *
     * <p>签名校验是**部署级开关**：开了就必须签——不然一个坏包能混进插件目录。</p>
     */
    @Test
    void rejectsUnsignedPackageWhenSignatureVerificationIsOn(@TempDir Path root) throws Exception {
        Fixture fixture = fixtureWithSigner(root);

        assertEquals(1006, code(() -> fixture.installer().install(demoPackage(), null)),
                "开了签名校验却没给签名 → 拒");
        assertFalse(new File(root.toFile(), "demo.zip").exists(), "拒掉的包不落盘");
    }

    /** 开了签名校验 → **签名不匹配**当场拒，包也不落盘。 */
    @Test
    void rejectsPackageWithWrongSignature(@TempDir Path root) throws Exception {
        Fixture fixture = fixtureWithSigner(root);

        assertEquals(1006, code(() -> fixture.installer().install(demoPackage(), "不是合法签名")),
                "签名不匹配 → 拒");
        assertFalse(new File(root.toFile(), "demo.zip").exists(), "拒掉的包不落盘");
    }

    /** 开了签名校验 → **签名正确**就装得上（正向路径，别只钉失败分支）。 */
    @Test
    void installsPackageWithCorrectSignature(@TempDir Path root) throws Exception {
        java.security.KeyPair pair = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Fixture fixture = fixtureWithKeyPair(root, pair);
        byte[] packageBytes = demoPackage();

        String privateKey = java.util.Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
        String signature = PluginPackageSigner.sign(packageBytes, privateKey);

        Map<String, Object> result = fixture.installer().install(packageBytes, signature);
        assertEquals("demo", result.get("id"), "签名正确 → 装得上");
        assertTrue(new File(root.toFile(), "demo.zip").isFile(), "包已落盘");
    }

    /** 清单**解析失败**（不是合法 JSON）→ 1001（是调用方的包有问题，不是平台内部错）。 */
    @Test
    void rejectsPackageWithUnparsableManifest(@TempDir Path root) {
        Fixture fixture = fixture(root);

        byte[] packageBytes = zip(Map.of("plugin.json", "{ 这不是 JSON"));

        assertEquals(1001, code(() -> fixture.installer().install(packageBytes, null)),
                "清单解析失败 → 1001，不是 1007");
    }

    /** 清单**缺 id** → 1001（id 是落盘名的来源，缺了没法装）。 */
    @Test
    void rejectsPackageWhoseManifestHasNoId(@TempDir Path root) {
        Fixture fixture = fixture(root);

        byte[] packageBytes = zip(Map.of("plugin.json", "{\"name\": \"没 id 的包\"}"));

        assertEquals(1001, code(() -> fixture.installer().install(packageBytes, null)),
                "清单缺 id → 1001");
    }

    /**
     * 落盘时 {@code renameTo} 失败（目标已被占用等）→ **回退到直接写**。
     *
     * <p>为什么要有回退：Windows 上目标文件被别的进程占着时 {@code renameTo} 会失败，
     * 但内容还是得写进去（覆盖安装）。宁可覆盖成功，不要整个装不上。</p>
     */
    @Test
    void fallsBackToDirectWriteWhenRenameFails(@TempDir Path root) throws Exception {
        Fixture fixture = fixture(root);

        // 先占住目标文件：Windows 上 renameTo 到已存在的文件会失败
        Files.writeString(root.resolve("demo.zip"), "占位", StandardCharsets.UTF_8);

        Map<String, Object> result = fixture.installer().install(demoPackage(), null, "demo.zip");

        assertEquals("demo", result.get("id"), "renameTo 失败也要装得上");
        assertTrue(new File(root.toFile(), "demo.zip").length() > 2, "目标文件被真内容覆盖了");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private record Fixture(PluginInstaller installer, PluginRegistry registry) {
    }

    private static Fixture fixture(Path pluginRoot) {
        return fixtureWithSigner(pluginRoot, null);
    }

    /**
     * 建一个**开了签名校验**的安装器。
     *
     * <p>公钥用现场生成的 Ed25519 密钥对（私钥不外泄、也不依赖任何固定测试密钥）。</p>
     */
    private static Fixture fixtureWithSigner(Path pluginRoot) {
        try {
            return fixtureWithKeyPair(pluginRoot,
                    java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    /** 用**给定的密钥对**建签名校验的安装器（签名与验签必须是同一对）。 */
    private static Fixture fixtureWithKeyPair(Path pluginRoot, java.security.KeyPair pair) {
        String publicKey = java.util.Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        return fixtureWithSigner(pluginRoot, new PluginSignatureVerifier(publicKey));
    }

    private static Fixture fixtureWithSigner(Path pluginRoot, PluginSignatureVerifier signatures) {
        PluginRegistry registry = new PluginRegistry(new SystemConfigStore(database), new MenuConfigStore(database), true);
        Router router = new Router();
        PluginRuntime runtime = new PluginRuntime(router, database, new PluginLoader(new ObjectMapper()),
                registry, "sqlite", pluginRoot.toFile(), signatures);
        PluginInstaller installer = new PluginInstaller(runtime, registry, new ObjectMapper(), pluginRoot.toFile(), signatures);
        return new Fixture(installer, registry);
    }

    private static byte[] demoPackage() {
        return zip(Map.of("plugin.json", "{\"id\": \"demo\", \"name\": \"演示\", \"version\": \"1.2\"}"));
    }

    private static byte[] zip(Map<String, String> entries) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> e : new LinkedHashMap<>(entries).entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.finish();
            return bytes.toByteArray();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    /** 跑一段会抛 {@link ApiException} 的调用，取它的错误码；没抛返回 0。 */
    private static int code(Runnable call) {
        try {
            call.run();
            return 0;
        } catch (ApiException ex) {
            return ex.getCode();
        }
    }
}
