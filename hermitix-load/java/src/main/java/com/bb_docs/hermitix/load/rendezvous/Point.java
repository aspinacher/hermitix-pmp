package com.bb_docs.hermitix.load.rendezvous;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 一个集合点。与 Go 版 {@code internal/rendezvous.Point} 语义对应。
 *
 * <p>用途：让 N 个虚拟用户在同一点会齐后<b>同时</b>放行，制造瞬时并发峰值。
 * 这比"各自 think 相同时间"可靠得多——后者会被调度抖动抹平。
 *
 * <p><b>为什么需要 generation（代数）</b>：放行后用同一把锁等下一批时，
 * 必须让"上一批刚被唤醒的用户"与"下一批刚到的新用户"不混在一起。
 * 没有代数区分，慢一拍的用户会跟着下一批一起被放走——而现象是
 * "集合点有时生效有时不生效"，极难排查。
 */
public final class Point {

    /** 等待结果。与 Go 的三种返回值（nil / ErrTimeout / ErrStopped）对应。 */
    public enum Outcome {
        /** 到齐放行。 */
        RELEASED,
        /** 等待超时（仍继续执行，只是这批没能同时打出）。 */
        TIMEOUT,
        /** 场景已结束，等待者应立即返回。 */
        STOPPED
    }

    private final ReentrantLock lock = new ReentrantLock();
    /** 放行信号：每次放行/停止都 signalAll，等待者用代数判断自己那批是否已放。 */
    private final Condition releaseSignal = lock.newCondition();

    /** 约定的会齐人数。 */
    private int expected;
    /** 已到达且在等的用户数（不含最后一个到达者）。 */
    private int waiting;
    /** 第几批。 */
    private long generation;
    /** 等待上限（毫秒）。0 表示无限等。 */
    private long timeoutMs;
    /** 场景是否已结束。 */
    private boolean stopped;
    /** 超时批次数（"有多少批没到齐"的报表依据）。 */
    private int timeouts;

    /**
     * 构造集合点。
     *
     * <p>expected &lt;= 0 表示"来多少都立即放行"（等价关闭集合点），
     * 避免用户忘配时整个压测卡死。
     */
    public Point(int expected, long timeoutMs) {
        this.expected = expected <= 0 ? 1 : expected;
        this.timeoutMs = timeoutMs;
    }

    /** 设置等待上限。不设上限时一个用户卡在集合点会让整批跟着卡死。 */
    public void setTimeout(long timeoutMs) {
        lock.lock();
        try {
            this.timeoutMs = timeoutMs;
        } finally {
            lock.unlock();
        }
    }

    /**
     * 到达集合点并等待到齐。
     *
     * <p>返回 {@link Outcome#RELEASED} 表示正常放行；
     * {@link Outcome#TIMEOUT} 表示超时未到齐（仍继续执行，只记一笔超时）；
     * {@link Outcome#STOPPED} 表示场景已结束。
     */
    public Outcome waitFor() {
        lock.lock();
        try {
            if (stopped) {
                return Outcome.STOPPED;
            }

            long gen = generation;
            waiting++;

            if (waiting >= expected) {
                // 我是最后一个：放行整批。
                waiting = 0;
                generation++;
                releaseSignal.signalAll();
                return Outcome.RELEASED;
            }

            long timeout = timeoutMs;
            long deadline = timeout > 0 ? System.nanoTime() + timeout * 1_000_000L : 0;

            // 等到"我这一代被放行"或"场景停止"。
            while (generation == gen && !stopped) {
                if (timeout <= 0) {
                    // 无超时配置：无限等。危险但保留——
                    // 某些场景确实要"死等"，由用户自己负责。
                    releaseSignal.await();
                    continue;
                }
                long remain = deadline - System.nanoTime();
                if (remain <= 0) {
                    // 只有仍是本代且在等的才算超时：可能已被放行过。
                    if (gen == generation && waiting > 0) {
                        timeouts++;
                    }
                    return Outcome.TIMEOUT;
                }
                releaseSignal.await(remain, TimeUnit.NANOSECONDS);
            }

            if (stopped && gen == generation) {
                return Outcome.STOPPED;
            }
            return Outcome.RELEASED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Outcome.STOPPED;
        } finally {
            lock.unlock();
        }
    }

    /**
     * 关闭集合点，唤醒所有等待者。
     *
     * <p>场景结束时必须调用，否则残留的等待者会挂到进程退出。
     */
    public void stop() {
        lock.lock();
        try {
            if (stopped) {
                return;
            }
            stopped = true;
            releaseSignal.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /** 当前在等的用户数（报表展示用）。 */
    public int waiting() {
        lock.lock();
        try {
            return waiting;
        } finally {
            lock.unlock();
        }
    }

    /**
     * 超时的批次数。
     *
     * <p>大于 0 说明"有的批没到齐就放了"——通常是并发数配得不够，
     * 或部分用户卡在别处。这个数字是重要的诊断线索。
     */
    public int timeouts() {
        lock.lock();
        try {
            return timeouts;
        } finally {
            lock.unlock();
        }
    }

    /** 约定的会齐人数。 */
    public int expected() {
        lock.lock();
        try {
            return expected;
        } finally {
            lock.unlock();
        }
    }
}