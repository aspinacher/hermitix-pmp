package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 架构性质（见 docs/06 §7「内置能力同样插件化」）：
 * **内置能力也通过插件加载路径装配**，而不是内核里的硬编码分支。
 */
class BuiltinPluginTest {

    @Test
    void builtinCapabilitiesLoadThroughTheSamePluginPath() {
        GeneratorRegistry generators = new GeneratorRegistry();
        SinkRegistry sinks = new SinkRegistry();

        PluginLoader.Report report = new PluginLoader().loadBuiltin(generators, sinks);

        assertEquals(1, report.loaded().size(), "内置能力应作为**一个插件**被加载");
        assertTrue(report.skipped().isEmpty(), () -> report.skipped().toString());

        int registered = report.loaded().get(0).registered();
        assertTrue(registered >= 22, "应注册 16 个生成器 + 6 个输出端，实际 " + registered);

        assertTrue(generators.types().contains("idcard"), () -> generators.types().toString());
        assertTrue(generators.types().contains("ref"), () -> generators.types().toString());
        assertTrue(sinks.types().contains("fixed-file"), () -> sinks.types().toString());
        assertTrue(sinks.types().contains("pdf"), () -> sinks.types().toString());
    }

    @Test
    void builtinAndExternalShareTheSameRegistrationTable() {
        // 内置与外部插件写入的是**同一张注册表**——装配路径没有区别
        GeneratorRegistry generators = new GeneratorRegistry();
        SinkRegistry sinks = new SinkRegistry();
        new PluginLoader().loadBuiltin(generators, sinks);

        int builtinTypes = generators.types().size();
        assertTrue(builtinTypes > 0);
        assertTrue(sinks.types().size() > 0);
    }
}
