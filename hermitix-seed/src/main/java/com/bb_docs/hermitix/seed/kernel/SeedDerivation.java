package com.bb_docs.hermitix.seed.kernel;

/**
 * 种子派生：把 {@code (运行种子, 实体, 字段, 行号, 用途)} 混合为一个确定性种子
 * （见 docs/11 §4）。
 *
 * <p>性质：同一坐标永远得到同一条流；改动任一维度不影响其它维度的流——
 * 这是「可复现 + 分片并行」的基础。
 */
public final class SeedDerivation {

    private SeedDerivation() {
    }

    /**
     * 派生种子。
     *
     * @param purpose 用途，如 {@code "value"} / {@code "map"} / {@code "reroll#1"}
     */
    public static long derive(long runSeed, String entity, String field, long rowIndex, String purpose) {
        long h = mix64(runSeed);
        h = mix64(h ^ hash(entity));
        h = mix64(h ^ hash(field));
        h = mix64(h ^ rowIndex);
        h = mix64(h ^ hash(purpose));
        return h;
    }

    /** SplitMix64 混合函数：充分打散低位，避免坐标相邻导致种子相邻。 */
    static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** 64 位字符串哈希（FNV-1a 变体）；{@code null} 视作空串。 */
    static long hash(String s) {
        long h = 0xCBF29CE484222325L;
        if (s != null) {
            for (int i = 0; i < s.length(); i++) {
                h ^= s.charAt(i);
                h *= 0x100000001B3L;
            }
        }
        return h;
    }
}
