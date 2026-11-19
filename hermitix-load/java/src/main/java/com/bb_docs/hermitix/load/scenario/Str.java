package com.bb_docs.hermitix.load.scenario;

import java.util.List;
import java.util.Map;

/** 绑定工具：把 snakeyaml 解出的 Map 值安全转成标量（缺失/类型不符给零值）。 */
final class Str {

    private Str() {
    }

    static String str(Map<?, ?> m, String key) {
        Object v = m.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    static int intOf(Map<?, ?> m, String key) {
        return (int) dbl(m, key);
    }

    static boolean boolOf(Map<?, ?> m, String key) {
        Object v = m.get(key);
        return v instanceof Boolean b && b;
    }

    static double dbl(Map<?, ?> m, String key) {
        Object v = m.get(key);
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        return 0;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Map<?, ?> m, String key) {
        Object v = m.get(key);
        return v instanceof Map ? (Map<String, Object>) v : null;
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Map<?, ?> m, String key) {
        Object v = m.get(key);
        return v instanceof List ? (List<Object>) v : null;
    }
}
