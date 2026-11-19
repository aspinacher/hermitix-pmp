package com.bb_docs.hermitix.load.throttle;

/**
 * open 模式：不流控，跑满为止。
 *
 * <p>与 Go 版 {@code internal/throttle.Open} 对应——所有方法都是空实现，
 * 因为"不限速"就是不拦。
 */
public final class Open implements Limiter {

    @Override
    public void acquire() {
    }

    @Override
    public boolean tryAcquire() {
        return true;
    }

    @Override
    public void stop() {
    }

    @Override
    public void adjustTPS(int tps) {
    }

    @Override
    public int currentTPS() {
        return 0;
    }
}
