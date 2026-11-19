package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 生成器与输出端注册表（内置 + 已加载插件），三端共用（见 docs/06 §4）。 */
public record Registries(GeneratorRegistry generators, SinkRegistry sinks) {

    /** 装配内置能力并加载插件；加载情况通过回调上报，便于各端用不同方式呈现。 */
    public static Registries withPlugins(List<Path> pluginDirs, PluginLog log) {
        return withPlugins(pluginDirs, PluginPolicy.allowAll(), log);
    }

    /** 按准入策略加载插件（见 docs/06 §9）：先内置、后外部，走同一注册路径。 */
    public static Registries withPlugins(List<Path> pluginDirs, PluginPolicy policy, PluginLog log) {
        GeneratorRegistry generators = new GeneratorRegistry();
        SinkRegistry sinks = new SinkRegistry();
        PluginLoader loader = new PluginLoader();
        loader.loadBuiltin(generators, sinks);
        PluginLoader.Report report = loader.load(pluginDirs, generators, sinks, policy);
        for (PluginLoader.Loaded plugin : report.loaded()) {
            log.loaded(plugin.name() + " " + plugin.version() + "（注册 " + plugin.registered()
                    + " 项，来源 " + shortHash(plugin.sha256()) + "）");
        }
        for (String skipped : report.skipped()) {
            log.skipped(skipped);
        }
        return new Registries(generators, sinks);
    }

    private static String shortHash(String sha256) {
        return sha256 == null || sha256.length() < 8 ? "(未知)" : "sha256:" + sha256.substring(0, 8);
    }

    /** 插件目录：工作区级 + 用户级（见 docs/06 §4）。 */
    public static List<Path> pluginDirs(Path workspace) {
        List<Path> dirs = new ArrayList<>();
        dirs.add(workspace.resolve(".hermitix-seed/plugins"));
        dirs.add(Path.of(System.getProperty("user.home"), ".hermitix-seed", "plugins"));
        return dirs;
    }

    /** 插件加载情况回调。 */
    public interface PluginLog {

        void loaded(String description);

        void skipped(String reason);
    }
}
