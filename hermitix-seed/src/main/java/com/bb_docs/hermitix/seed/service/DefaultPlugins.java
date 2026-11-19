package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;

/**
 * 内置能力的装配（见 docs/06 §7「内置能力同样插件化」）。
 *
 * <p>实现上**不再硬编码每个生成器**，而是让 {@link PluginLoader} 读内置清单
 * {@code META-INF/hermitix/builtin.json}、走与第三方插件相同的注册路径装配。
 * 这样「内置」与「外部」插件在架构上没有区别。
 */
public final class DefaultPlugins {

    private DefaultPlugins() {
    }

    public static GeneratorRegistry generators() {
        GeneratorRegistry generators = new GeneratorRegistry();
        new PluginLoader().loadBuiltin(generators, new SinkRegistry());
        return generators;
    }

    public static SinkRegistry sinks() {
        SinkRegistry sinks = new SinkRegistry();
        new PluginLoader().loadBuiltin(new GeneratorRegistry(), sinks);
        return sinks;
    }
}
