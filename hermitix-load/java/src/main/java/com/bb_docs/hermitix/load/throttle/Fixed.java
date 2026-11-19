package com.bb_docs.hermitix.load.throttle;

import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 令牌桶：精确控 TPS。
 *
 * <p>与 Go 版 {@code internal/throttle.Fixed}（底层是
 * {@code golang.org/x/time/rate.Limiter}）语义对应：
 *
 * <ul>
 *   <li>速率 tps 个令牌/秒</li>
 *   <li>桶容量（burst）= tps：即允许最多积压 1 秒的量</li>
 *   <li>{@link #acquire()} 阻塞到有令牌；{@link #tryAcquire()} 不阻塞</li>
 * </ul>
 *
 * <p><b>为什么自己实现而不用现成的库</b>：Java 侧没有"标准库级的令牌桶"，
 * 而引第三方库会让 java/thirdparty 多一个依赖、且那库的行为要与 Go 版
 * 对齐还得逐条验。自己写 60 行、可对照 Go 的 rate.Limiter 逐条读，
 * 反而更可控。
 *
 * <p><b>与 Go 版的一个刻意差异</b>：Go 的 {@code rate.Limiter.Wait} 会按
 * 等待时长预扣令牌（burst 不足时会返回 error）。这里用"等到攒够"的方式，
 * 语义上等价于 Go 版的常态路径（Go 版在 ctx 无 deadline 时行为一致）。
 */
public final class Fixed implements Limiter {

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition available = lock.newCondition();

    /** 每秒产生的令牌数（浮点，允许非整数 TPS）。 */
    private double limit;
    /** 桶容量：最多积压多少令牌。 */
    private double burst;

    /** 当前桶里的令牌数。 */
    private double tokens;
    /** 上次补充令牌的时刻（纳秒）。 */
    private long lastNanos;

    /**
     * 构造固定 TPS 流控器。
     *
     * <p>tps <= 0 视为不限速（调用方应已由 scenario 校验拦住，
     * 这里兜底避免误把 TPS 设成 0 就完全放不出请求）。
     */
    public Fixed(int tps) {
        if (tps <= 0) {
            this.limit = Double.POSITIVE_INFINITY;
            this.burst = Double.POSITIVE_INFINITY;
            this.tokens = Double.POSITIVE_INFINITY;
        } else {
            this.limit = tps;
            this.burst = tps;
            this.tokens = tps;   // 起步就是满桶，与 Go 版 rate.NewLimiter(rate.Limit(tps), tps) 一致
        }
        this.lastNanos = System.nanoTime();
    }

    /**
     * 阻塞直到拿到一个令牌。
     *
     * <p>不提供可取消的等待：调度线程的语义是"等下去直到能放行"，
     * 取消会让压测静默中断，比阻塞更难排查。
     */
    public void acquire() {
        if (Double.isInfinite(limit)) {
            return;
        }
        lock.lock();
        try {
            while (true) {
                refill();
                if (tokens >= 1.0) {
                    tokens -= 1.0;
                    return;
                }
                // 需要等多久才够一个令牌。
                double waitSeconds = (1.0 - tokens) / limit;
                long nanos = (long) (waitSeconds * 1e9);
                if (nanos <= 0) {
                    nanos = 1;   // 至少让出一点，避免忙等
                }
                try {
                    available.awaitNanos(nanos);
                } catch (InterruptedException e) {
                    // 打断即视为"不等了"，但仍要拿到令牌——
                    // 放行一个请求比卡住整个压测更符合"等下去" 的语义。
                    Thread.currentThread().interrupt();
                    refill();
                    if (tokens >= 1.0) {
                        tokens -= 1.0;
                        return;
                    }
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /** 拿得到就拿，拿不到返回 false。不阻塞。 */
    public boolean tryAcquire() {
        if (Double.isInfinite(limit)) {
            return true;
        }
        lock.lock();
        try {
            refill();
            if (tokens >= 1.0) {
                tokens -= 1.0;
                return true;
            }
            return false;
        } finally {
            lock.unlock();
        }
    }

    /** 无操作（Go 版也是空实现——限流器本身没有需要停的资源）。 */
    public void stop() {
    }

    /**
     * 运行中调整目标 TPS。
     *
     * <p>tps <= 0 忽略：调成 0 等于"完全放不出请求"，
     * 那应该是配置错误而不是运行中的一次操作（Go 版同样忽略）。
     *
     * <p><b>桶里积压的令牌不需要按新旧速率折算</b>：{@code refill()} 每次都会把
     * tokens 夹到 burst 上限，而 burst 随 tps 一起变小，所以调低速率后
     * 桶里最多剩新上限那么多令牌——实测调 1000→10 后连续放行 10 个就停，
     * 与"折算过"的结果完全一样。
     *
     * <p>（曾以为必须折算，否则旧速率积压的令牌会一次性放出来。实测证明
     * burst 上限已经挡住了那波——多写一行"折算"反而是给自己添误解。）
     */
    public void adjustTPS(int tps) {
        if (tps <= 0) {
            return;
        }
        lock.lock();
        try {
            limit = tps;
            burst = tps;
            refill();
            available.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /** 当前生效的目标 TPS。不限速时返回 0。 */
    public int currentTPS() {
        lock.lock();
        try {
            if (Double.isInfinite(limit)) {
                return 0;
            }
            return (int) limit;
        } finally {
            lock.unlock();
        }
    }

    /** 按经过的时间补充令牌。 */
    private void refill() {
        long now = System.nanoTime();
        if (now <= lastNanos) {
            return;
        }
        double elapsedSeconds = (now - lastNanos) / 1e9;
        tokens = Math.min(burst, tokens + elapsedSeconds * limit);
        lastNanos = now;
    }
}
