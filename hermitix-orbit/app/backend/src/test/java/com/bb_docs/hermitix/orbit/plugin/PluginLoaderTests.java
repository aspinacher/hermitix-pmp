package com.bb_docs.hermitix.orbit.plugin;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件装载器（{@link PluginLoader}）的**错误契约与归档路径**：清单读不到、清单里 handler 没写 /
 * 写成了不实现对应接口的类、类实例化不出来——每一条都要**抛得清楚**（带插件 id 与类名），
 * 而不是后面某处空指针。
 *
 * <p>测试落在 `target/plugin-loader-tests/` 下（本地产物目录，随手可清），不往系统临时目录写。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class PluginLoaderTests {

    /** ops 节点 handler 的真实类名（实现 {@code ApiHandler}，不是 Hook/Event/Scheduled）。 */
    private static final String OPS_NODE = "com.bb_docs.hermitix.orbit.ops.OpsDeviceTypeHandler";

    private final ObjectMapper json = new ObjectMapper();
    private final PluginLoader loader = new PluginLoader(json);

    // ───────────────── 目录清单 ─────────────────

    @Test
    void missingManifestFileReturnsNull() throws Exception {
        Path dir = scratch("no-manifest");

        assertNull(loader.readManifest(dir.toFile()), "目录里没有 module.json → null（不是抛）");
    }

    @Test
    void manifestIdFallsBackToDirectoryName() throws Exception {
        Path dir = scratch("id-fallback");
        Files.writeString(dir.resolve("module.json"), "{ \"name\": \"无 id 的清单\" }");

        PluginManifest manifest = loader.readManifest(dir.toFile());

        assertEquals(dir.getFileName().toString(), manifest.id, "清单没写 id → 用目录名兜底");
    }

    // ───────────────── 归档清单 ─────────────────

    @Test
    void archiveWithoutManifestReturnsNull() throws Exception {
        File archive = zip("no-manifest.zip", Map.of("readme.txt", "nothing here"));

        assertNull(loader.readManifestFromArchive(archive, "fallback"), "包里没有 module.json → null");
    }

    @Test
    void archiveManifestIdFallsBackToFileName() throws Exception {
        File archive = zip("id-fallback.zip", Map.of("module.json", "{ \"name\": \"无 id\" }"));

        PluginManifest manifest = loader.readManifestFromArchive(archive, "from-archive");

        assertEquals("from-archive", manifest.id, "包内清单没写 id → 用调用方给的 fallbackId");
    }

    @Test
    void archiveReadFailureIsWrappedReadably() throws Exception {
        Path notAZip = scratch("broken-archive").resolve("broken.zip");
        Files.writeString(notAZip, "这不是一个 zip");

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> loader.readManifestFromArchive(notAZip.toFile(), "x"));

        assertTrue(ex.getMessage().contains("读取插件包失败") && ex.getMessage().contains("broken.zip"),
                "报错应带「读取插件包失败」与文件名：" + ex.getMessage());
    }

    @Test
    void loadJavaArchiveGetsItsOwnClassLoader() throws Exception {
        File archive = zip("manual.zip", Map.of("module.json", "{ \"id\": \"manual\" }"));
        PluginManifest manifest = loader.readManifestFromArchive(archive, "manual");

        PluginLoader.LoadedPlugin plugin = loader.loadJavaArchive(archive, manifest);

        assertSame(manifest, plugin.manifest);
        assertEquals(archive, plugin.directory, "jar 插件的 directory 就是包文件");
        assertInstanceOf(URLClassLoader.class, plugin.classLoader, "jar 插件用独立类加载器");
        assertTrue(plugin.classLoader != PluginLoader.class.getClassLoader(), "不是应用类加载器");
    }

    // ───────────────── handler 契约 ─────────────────

    @Test
    void routeHandlerForRejectsMissingHandler() throws Exception {
        PluginLoader.LoadedPlugin plugin = dirPlugin("missing-route-handler");

        assertTrue(assertThrows(IllegalStateException.class,
                () -> loader.routeHandlerFor(plugin, new LinkedHashMap<>()))
                .getMessage().contains("路由缺少 handler"), "没写 handler → 报「路由缺少 handler」");
    }

    /** 空白 handler **不算「没写」**（只挡 null / 空串），会走到实例化并失败——一样拦住，只是报错不同。 */
    @Test
    void routeHandlerForRejectsBlankHandlerViaInstantiation() throws Exception {
        PluginLoader.LoadedPlugin plugin = dirPlugin("blank-route-handler");

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> loader.routeHandlerFor(plugin, Map.of("handler", "  ")));

        assertTrue(ex.getMessage().contains("实例化插件类失败"), ex.getMessage());
    }

    @Test
    void routeHandlerForRejectsWrongType() throws Exception {
        PluginLoader.LoadedPlugin plugin = dirPlugin("wrong-type");

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> loader.routeHandlerFor(plugin, Map.of("handler", "java.lang.String")));

        assertTrue(ex.getMessage().contains("未实现 ApiHandler 或 SseHandler"), ex.getMessage());
    }

    @Test
    void hookEventAndTaskHandlersRejectMissingHandler() throws Exception {
        PluginLoader.LoadedPlugin plugin = dirPlugin("missing-handlers");

        assertTrue(assertThrows(IllegalStateException.class,
                () -> loader.hookHandlerFor(plugin, Map.of())).getMessage().contains("钩子缺少 handler"));
        assertTrue(assertThrows(IllegalStateException.class,
                () -> loader.eventHandlerFor(plugin, Map.of())).getMessage().contains("事件缺少 handler"));
        assertTrue(assertThrows(IllegalStateException.class,
                () -> loader.scheduledTaskHandlerFor(plugin, Map.of())).getMessage().contains("定时任务缺少 handler"));
    }

    @Test
    void hookEventAndTaskHandlersRejectWrongType() throws Exception {
        PluginLoader.LoadedPlugin plugin = dirPlugin("wrong-types");

        // OpsDeviceTypeHandler 是 ApiHandler，不是钩子 / 事件 / 定时任务处理器
        assertTrue(assertThrows(IllegalStateException.class,
                () -> loader.hookHandlerFor(plugin, Map.of("handler", OPS_NODE)))
                .getMessage().contains("钩子处理器未实现 HookHandler"));
        assertTrue(assertThrows(IllegalStateException.class,
                () -> loader.eventHandlerFor(plugin, Map.of("handler", OPS_NODE)))
                .getMessage().contains("事件处理器未实现 EventHandler"));
        assertTrue(assertThrows(IllegalStateException.class,
                () -> loader.scheduledTaskHandlerFor(plugin, Map.of("handler", OPS_NODE)))
                .getMessage().contains("定时任务处理器未实现 ScheduledTaskHandler"));
    }

    @Test
    void instantiateWithoutNoArgConstructorFailsReadably() throws Exception {
        PluginLoader.LoadedPlugin plugin = dirPlugin("no-default-ctor");

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> loader.routeHandlerFor(plugin, Map.of("handler", "java.io.File")));

        assertTrue(ex.getMessage().contains("实例化插件类失败") && ex.getMessage().contains("java.io.File"),
                "应说清是哪个类实例化失败：" + ex.getMessage());
    }

    // ───────────────── 夹具 ─────────────────

    /** 目录插件：一个只写了 id 的 `module.json`。 */
    private PluginLoader.LoadedPlugin dirPlugin(String name) throws Exception {
        Path dir = scratch(name);
        Files.writeString(dir.resolve("module.json"), "{ \"id\": \"" + name + "\" }");
        return loader.load(dir.toFile(), loader.readManifest(dir.toFile()));
    }

    /** 在 target/ 下建一个 zip（条目名 → 文本内容），返回包文件。 */
    private File zip(String name, Map<String, String> entries) throws IOException {
        Path archive = scratch("archives").resolve(name);
        Files.deleteIfExists(archive);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(archive))) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return archive.toFile();
    }

    private static Path scratch(String name) throws IOException {
        return Files.createDirectories(Path.of("target", "plugin-loader-tests", name));
    }
}
