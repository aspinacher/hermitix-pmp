package com.bb_docs.hermitix.load.throttle;

import java.util.concurrent.Semaphore;

/**
 * closed 模式：固定并发用户数（LoadRunner 行为）。
 *
 * <p>与 Go 版 {@code internal/throttle.Closed} 对应：信号量限的是
 * "同时在跑的虚拟用户迭代数"，不是线程数。
 * 所以同样的 users 可以配任意数量的工作线程。
 *
 * <p><b>关键：没有 release。</b> Go 版同样没有，且明确记了原因
 * （internal/agent/agent.go 的 rateLimited 注释）：
 * "closed 的信号量没有对应 Release，误用会让请求永久阻塞"。
 * 所以这个信号量是**每个虚拟用户持有一次**（启动时取，整个生命周���不还），
 * <b>不是每个请求取一次</b>。按请求取就永远还不回去。
 *
 * <p>要限制并发用户数，正确的用法是 users（虚拟用户数）本身，
 * 而 closed 的信号量是最后一道闸——两者语义不同，不要混用。
 *
 * <p>容量在构造时定死，运行中不可改：Java 的 Semaphore 容量可变，
 * 但"扩容"要换一个新信号量 + 迁移在途名额才能做到，那会引入
 * 一边 acquire 一边换底桶的竞态。真正要改并发是另一件事——
 * users 决定虚拟用户数（增减执行主体）。
 *
 * <p>Go 版曾有 Resize/Target/InFlight 等方法，均已删除：
 * 全无生产调用方，且 Resize 只改 target 不改容量，对实际限流完全无效——
 * 一个看着能用的 API 比没有更坏。
 */
public final class Closed implements Limiter {

    private final Semaphore sem;

    /**
     * 在途名额数。
     *
     * <p>自己计数而不用 {@code Semaphore.getInProgressCount()}：
     * 那是 Java 21 才有的方法，而本项目要能在更早的 JRE 上编译
     * （docs/12 §2.1 要求 JDK 21+，但用 JDK 17 也能编是好事——
     * 用户手上的 GraalVM 版本不一定是最新的）。
     */
    private final java.util.concurrent.atomic.AtomicInteger inProgress =
            new java.util.concurrent.atomic.AtomicInteger();

    /** 构造并发上限为 users 的流控器。users <= 0 兜底成 1。 */
    public Closed(int users) {
        if (users <= 0) {
            users = 1;
        }
        this.sem = new Semaphore(users);
    }

    @Override
    public void acquire() {
        sem.acquireUninterruptibly();
        inProgress.incrementAndGet();
    }

    @Override
    public boolean tryAcquire() {
        if (!sem.tryAcquire()) {
            return false;
        }
        inProgress.incrementAndGet();
        return true;
    }

    @Override
    public void stop() {
    }

    @Override
    public void adjustTPS(int tps) {
        // 并发模式没有 TPS 概念：调它是空操作，
        // 而不是把它悄悄降级成别的模式。
    }

    @Override
    public int currentTPS() {
        // 该模式下 TPS 不适用，返回 0（界面据此显示"改 TPS"无效）。
        return 0;
    }

    /** 当前在途的名额数。诊断用。 */
    public int inFlight() {
        return inProgress.get();
    }
}
