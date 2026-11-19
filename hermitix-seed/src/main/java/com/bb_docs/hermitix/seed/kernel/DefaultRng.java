package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.spi.Rng;

import java.util.SplittableRandom;

/**
 * 确定性随机流：封装 JDK {@link SplittableRandom}，种子由 {@link SeedDerivation} 派生。
 * 禁止在别处使用全局随机（见 docs/11 §4）。
 */
public final class DefaultRng implements Rng {

    private final SplittableRandom random;

    public DefaultRng(long seed) {
        this.random = new SplittableRandom(seed);
    }

    /** 按坐标派生一条流。 */
    public static DefaultRng of(long runSeed, String entity, String field, long rowIndex, String purpose) {
        return new DefaultRng(SeedDerivation.derive(runSeed, entity, field, rowIndex, purpose));
    }

    @Override
    public long nextLong() {
        return random.nextLong();
    }

    @Override
    public long nextLong(long origin, long bound) {
        return random.nextLong(origin, bound);
    }

    @Override
    public int nextInt(int origin, int bound) {
        return random.nextInt(origin, bound);
    }

    @Override
    public double nextDouble() {
        return random.nextDouble();
    }

    @Override
    public double nextDouble(double origin, double bound) {
        return random.nextDouble(origin, bound);
    }

    @Override
    public boolean nextBoolean() {
        return random.nextBoolean();
    }
}
