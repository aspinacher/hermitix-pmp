package com.bb_docs.hermitix.seed.service;

import java.util.Set;

/**
 * 插件准入策略（见 docs/06 §9）：可要求「只加载白名单内的插件」。
 *
 * <p>生产环境建议开启；开发环境可放开（{@link #allowAll()}）。
 */
public record PluginPolicy(boolean enforceWhitelist, Set<String> whitelist) {

    public PluginPolicy {
        whitelist = whitelist == null ? Set.of() : Set.copyOf(whitelist);
    }

    public static PluginPolicy allowAll() {
        return new PluginPolicy(false, Set.of());
    }

    public boolean allows(String pluginId) {
        return !enforceWhitelist || whitelist.contains(pluginId);
    }
}
