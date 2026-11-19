package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.spi.Generator;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** 字段生成器「类型 → 实现」的注册表。 */
public final class GeneratorRegistry {

    private final Map<String, Generator> byType = new HashMap<>();

    public void register(Generator generator) {
        byType.put(generator.type(), generator);
    }

    public Generator get(String type) {
        Generator g = byType.get(type);
        if (g == null) {
            throw new IllegalArgumentException("未注册的字段生成器类型：" + type);
        }
        return g;
    }

    /** 按类型取生成器实例（不存在返回 {@code null}）——供 GUI/Web 读取其参数自描述。 */
    public Generator generator(String type) {
        return byType.get(type);
    }

    public Set<String> types() {
        return Set.copyOf(byType.keySet());
    }
}
