package com.bb_docs.hermitix.seed.kernel;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 字典注册表：字典名 → 有序值集合（见 docs/09 §2）。
 *
 * <p>值集合在运行开始时**快照**并保持顺序稳定，因此按行号取值确定、可复现。
 */
public final class DictRegistry {

    private final Map<String, List<String>> byName = new HashMap<>();

    public void register(String name, List<String> values) {
        byName.put(name, List.copyOf(values));
    }

    /** 取字典值集合；不存在返回 {@code null}。 */
    public List<String> values(String name) {
        return byName.get(name);
    }

    public Set<String> names() {
        return Set.copyOf(byName.keySet());
    }
}
