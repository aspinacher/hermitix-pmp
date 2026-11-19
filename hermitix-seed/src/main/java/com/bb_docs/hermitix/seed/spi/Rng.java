package com.bb_docs.hermitix.seed.spi;

/** 由种子派生的确定性随机流（见 docs/11 §4）。禁止使用全局随机（如 Math.random）。 */
public interface Rng {

    long nextLong();

    /** 返回 {@code [origin, bound)} 内的 long。 */
    long nextLong(long origin, long bound);

    /** 返回 {@code [origin, bound)} 内的 int。 */
    int nextInt(int origin, int bound);

    double nextDouble();

    /** 返回 {@code [origin, bound)} 内的 double。 */
    double nextDouble(double origin, double bound);

    boolean nextBoolean();
}
