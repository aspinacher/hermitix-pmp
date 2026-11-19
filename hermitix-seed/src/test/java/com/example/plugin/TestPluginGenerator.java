package com.example.plugin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.model.Value;

/**
 * 测试用第三方生成器插件（打进临时插件 JAR）。
 *
 * <p>放在 {@code com.example.plugin} 而不是测试类里：插件入口类不得位于内核包
 * {@code com.bb_docs.hermitix.*}（见 {@code PluginLoader#requireNotKernelPackage}），
 * 而嵌套在测试类里正好会落在 {@code ...hermitix-seed.service} 下、被自己的规则拦掉。
 * 真实的第三方插件本来就该用自己的包名——这反而更贴近生产形态。
 */
public final class TestPluginGenerator implements Generator {

    public TestPluginGenerator() {
    }

    @Override
    public String type() {
        return "测试生成器";
    }

    @Override
    public Value generate(GenContext ctx) {
        return Value.of("X");
    }
}
