package com.example.plugin;

import com.bb_docs.hermitix.seed.spi.NamingFunction;
import com.bb_docs.hermitix.seed.spi.model.NamingContext;

/**
 * 测试用 {@link NamingFunction} 桩：用于验证「未接线的 SPI 会得到明确报错」。
 *
 * <p>放在 {@code com.example.plugin} 而非 {@code com.bb_docs.hermitix.*}——
 * 后者会被 {@code PluginLoader#requireNotKernelPackage} 以「入口不得位于内核包」拒绝，
 * 那样就测不到真正想测的那条路径了。
 */
public final class TestPluginNamingFunction implements NamingFunction {

    public TestPluginNamingFunction() {
    }

    @Override
    public String name() {
        return "stubNamer";
    }

    @Override
    public String apply(NamingContext ctx, String arg) {
        return "STUB";
    }
}
