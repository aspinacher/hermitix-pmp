package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.spi.Sink;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** 输出端「类型 → 工厂」的注册表；每次创建新实例（Sink 有写状态）。 */
public final class SinkRegistry {

    private final Map<String, Supplier<Sink>> byType = new HashMap<>();

    public void register(String type, Supplier<Sink> factory) {
        byType.put(type, factory);
    }

    public Sink create(String type) {
        Supplier<Sink> factory = byType.get(type);
        if (factory == null) {
            throw new IllegalArgumentException("未注册的输出端类型：" + type);
        }
        return factory.get();
    }

    public Set<String> types() {
        return Set.copyOf(byType.keySet());
    }
}
