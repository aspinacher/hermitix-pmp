package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.HookHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 清单 {@code handler} 的**两种写法**（短 key / Java FQCN）都要能跑——
 * 即「上游资产问题清单」P-1 的方案：**短 key 原样查表 + FQCN 反射兜底**。
 *
 * <p>为什么值得测：跨语言重构分支（Go / Rust）的清单用短 key，主分支存量清单用 FQCN，
 * 两者在跨分支复用时会漂移。宿主同时认两种写法，存量 jar 才不必重打、新清单才能直接用。</p>
 *
 * @author aspinacher
 * @since 2026-10-17
 */
class PluginHandlerKeyTests {

    private final ObjectMapper json = new ObjectMapper();
    private final PluginLoader loader = new PluginLoader(json);

    /** ops 节点 handler 的真实类名（目录插件的类走应用类加载器，测试类路径上有）。 */
    private static final String OPS_NODE = "com.bb_docs.hermitix.orbit.ops.OpsDeviceTypeHandler";
    /** audit 钩子的真实类名。 */
    private static final String AUDIT_HOOK = "com.bb_docs.hermitix.orbit.audit.AfterRequestHook";

    // ───────────────── 短 key 原样查表 ─────────────────

    @Test
    void declaredShortKeyResolvesThroughTheTable(@TempDir Path dir) throws Exception {
        File pluginDir = writePlugin(dir, """
                {
                  "id": "ops",
                  "api": [{"method":"GET","path":"/api/v1/ops/nodes","handler":"ops.node"}],
                  "handlerKeys": {"ops.node": "%s"}
                }
                """.formatted(OPS_NODE));
        PluginLoader.LoadedPlugin plugin = loader.load(pluginDir, loader.readManifest(pluginDir));

        Object handler = loader.routeHandlerFor(plugin, Map.of("handler", "ops.node"));

        assertInstanceOf(ApiHandler.class, handler);
    }

    @Test
    void tableIsPopulatedEagerlyOnFirstLookup(@TempDir Path dir) throws Exception {
        File pluginDir = writePlugin(dir, """
                {
                  "id": "ops",
                  "handlerKeys": {"ops.node": "%s", "ops.gone": "com.bb_docs.hermitix.orbit.NoSuchHandler"}
                }
                """.formatted(OPS_NODE));
        PluginLoader.LoadedPlugin plugin = loader.load(pluginDir, loader.readManifest(pluginDir));

        assertTrue(plugin.handlerKeys == null, "装载时不该建表（多数插件不声明这段，白做反射）");

        Map<String, Object> table = PluginSupport.handlerKeys(plugin.manifest, plugin);

        assertEquals(1, table.size(), "实例化不了的条目不进来");
        assertTrue(table.containsKey("ops.node"));
        assertFalse(table.containsKey("ops.gone"));
    }

    // ───────────────── FQCN 反射兜底 ─────────────────

    @Test
    void fqcnStillResolvesWhenNoKeyDeclared(@TempDir Path dir) throws Exception {
        // 存量清单形态：只写 FQCN、不声明 handlerKeys —— 必须照旧能跑
        File pluginDir = writePlugin(dir, """
                {
                  "id": "ops",
                  "api": [{"method":"GET","path":"/api/v1/ops/nodes","handler":"%s"}]
                }
                """.formatted(OPS_NODE));
        PluginLoader.LoadedPlugin plugin = loader.load(pluginDir, loader.readManifest(pluginDir));

        assertTrue(PluginSupport.handlerKeys(plugin.manifest, plugin).isEmpty(), "没声明就该是空表");

        Object handler = loader.routeHandlerFor(plugin, Map.of("handler", OPS_NODE));
        assertInstanceOf(ApiHandler.class, handler);
    }

    @Test
    void undeclaredValueFallsBackToReflectionRatherThanFailing(@TempDir Path dir) throws Exception {
        // 清单写短 key、却没在 handlerKeys 里登记 —— 不能炸，按原值尝试即可
        File pluginDir = writePlugin(dir, """
                { "id": "ops", "handlerKeys": {"ops.other": "%s"} }
                """.formatted(OPS_NODE));
        PluginLoader.LoadedPlugin plugin = loader.load(pluginDir, loader.readManifest(pluginDir));

        Object handler = loader.routeHandlerFor(plugin, Map.of("handler", OPS_NODE));

        assertInstanceOf(ApiHandler.class, handler, "表里没有的值按反射兜底，仍是同一个类");
    }

    @Test
    void hooksAndScheduledTasksAcceptShortKeys(@TempDir Path dir) throws Exception {
        File pluginDir = writePlugin(dir, """
                {
                  "id": "audit",
                  "hookHandlers": {"afterRequest": "audit.afterRequest"},
                  "handlerKeys": {"audit.afterRequest": "%s"}
                }
                """.formatted(AUDIT_HOOK));
        PluginLoader.LoadedPlugin plugin = loader.load(pluginDir, loader.readManifest(pluginDir));

        HookHandler hook = loader.hookHandlerFor(plugin, Map.of("handler", "audit.afterRequest"));

        assertNotNull(hook, "钩子的 handler 也应支持短 key");
    }

    @Test
    void unknownHandlerFailsWithReadableMessage(@TempDir Path dir) throws Exception {
        File pluginDir = writePlugin(dir, "{ \"id\": \"ops\", \"api\": [] }");
        PluginLoader.LoadedPlugin plugin = loader.load(pluginDir, loader.readManifest(pluginDir));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> loader.routeHandlerFor(plugin, Map.of("handler", "com.bb_docs.hermitix.orbit.NoSuchHandler")));
        assertTrue(ex.getMessage().contains("ops") && ex.getMessage().contains("NoSuchHandler"),
                "报错应带插件 id 与类名，便于定位是哪份清单写错了：" + ex.getMessage());
    }

    @Test
    void handlerKeysTolerateEmptyAndBlankEntries(@TempDir Path dir) throws Exception {
        File pluginDir = writePlugin(dir, """
                {
                  "id": "ops",
                  "handlerKeys": {"": "%s", "ops.blank": "   ", "ops.good": "%s"}
                }
                """.formatted(OPS_NODE, OPS_NODE));
        PluginLoader.LoadedPlugin plugin = loader.load(pluginDir, loader.readManifest(pluginDir));

        Map<String, Object> table = PluginSupport.handlerKeys(plugin.manifest, plugin);

        assertEquals(1, table.size());
        assertTrue(table.containsKey("ops.good"));
    }

    // ───────────────── 清单解析 ─────────────────

    @Test
    void manifestParsesTheHandlerKeysSection(@TempDir Path dir) throws Exception {
        File pluginDir = writePlugin(dir, """
                { "id": "ops", "handlerKeys": {"ops.node": "%s"} }
                """.formatted(OPS_NODE));

        PluginManifest manifest = loader.readManifest(pluginDir);

        assertEquals(OPS_NODE, manifest.handlerKeys.get("ops.node"));
    }

    @Test
    void manifestWithoutTheSectionDefaultsToEmpty(@TempDir Path dir) throws Exception {
        File pluginDir = writePlugin(dir, "{ \"id\": \"ops\" }");

        PluginManifest manifest = loader.readManifest(pluginDir);

        assertNotNull(manifest.handlerKeys);
        assertTrue(manifest.handlerKeys.isEmpty(), "没声明就是这个字段的默认值，不是 null");
    }

    /** 建一个目录插件（一个 `module.json`），返回其目录。 */
    private File writePlugin(Path dir, String manifestJson) throws Exception {
        File pluginDir = Files.createDirectories(dir.resolve("p" + System.nanoTime())).toFile();
        Files.writeString(pluginDir.toPath().resolve("module.json"), manifestJson);
        return pluginDir;
    }
}
