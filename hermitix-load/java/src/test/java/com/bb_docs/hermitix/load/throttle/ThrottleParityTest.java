package com.bb_docs.hermitix.load.throttle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java 版 throttle 与 Go 版的口径一致性。
 *
 * <p>与 {@code MetricsParityTest} 同一条纪律：期望值来自 Go 侧的实测
 * （internal/throttle/throttle_test.go），不是"看起来对"。
 *
 * <p>流控是压测的**地基**——TPS 口径错了，后面所有数字都不可信，
 * 而它只在长时间跑之后才显形（短跑看不出差别）。
 */
class ThrottleParityTest {

    /** open 模式：全部放行，TPS 不适用（返回 0）。 */
    @Test
    void openModeNeverBlocks() {
        Open o = new Open();
        o.acquire();
        assertTrue(o.tryAcquire());
        o.adjustTPS(500);           // 不适用，但不应报错
        assertEquals(0, o.currentTPS());
    }

    /** closed 模式：并发上限是 users，超出就拿不到。 */
    @Test
    void closedModeLimitsConcurrency() {
        Closed c = new Closed(2);
        assertTrue(c.tryAcquire());
        assertTrue(c.tryAcquire());
        // 第三个拿不到：并发上限就是 2。
        assertFalse(c.tryAcquire());
        assertEquals(0, c.currentTPS(), "并发模式没有 TPS 概念");
    }

    /**
     * closed 模式：名额占满后 acquire 会阻塞。
     *
     * <p><b>没有 release</b>——与 Go 版一致，且这是刻意的：
     * Go 侧明确记着"closed 的信号量没有对应 Release，误用会让请求永久阻塞"
     *（internal/agent/agent.go 的 rateLimited 注释）。
     * 这个信号量是**每个虚拟用户持有一次**，不是每个请求取一次。
     *
     * <p>所以这条只验"占满后拿不到"，不验"释放后能拿到"——
     * 没有 release 可验。我第一版写了"释放后又能拿到"，
     * 于是同线程先占住再 acquire = 自己等自己，测试直接挂死。
     */
    @Test
    void closedModeBlocksWhenFull() {
        Closed c = new Closed(1);
        assertTrue(c.tryAcquire());
        assertFalse(c.tryAcquire(), "名额已满，不该再拿到");
        assertEquals(1, c.inFlight());
    }

    /** closed 模式：上限大于 1 时能拿到多个名额。 */
    @Test
    void closedModeAllowsUpToLimit() {
        Closed c = new Closed(3);
        assertTrue(c.tryAcquire());
        assertTrue(c.tryAcquire());
        assertTrue(c.tryAcquire());
        assertFalse(c.tryAcquire(), "第 4 个超出上限");
        assertEquals(3, c.inFlight());
    }

    /** fixed 模式：tps <= 0 视为不限速（兜底，避免完全放不出请求）。 */
    @Test
    void fixedZeroTpsMeansUnlimited() {
        Fixed f = new Fixed(0);
        f.acquire();               // 不该阻塞
        assertTrue(f.tryAcquire());
        assertEquals(0, f.currentTPS(), "不限速时当前 TPS 是 0");
    }

    /** fixed 模式：TPS 生效——1 秒内的放行次数不超过 tps（允许桶里已有的余量）。 */
    @Test
    void fixedModeLimitsRate() {
        Fixed f = new Fixed(20);
        long start = System.nanoTime();
        // 放行 40 个令牌需要约 1 秒（桶初始满 20，之后每秒补 20）。
        for (int i = 0; i < 40; i++) {
            f.acquire();
        }
        double elapsed = (System.nanoTime() - start) / 1e9;
        assertTrue(elapsed >= 0.9,
                "40 个令牌在 20 TPS 下至少要 0.9 秒，实得 " + elapsed);
    }

    /** fixed 模式：adjustTPS 改目标值，currentTPS 随之变。 */
    @Test
    void fixedAdjustChangesCurrent() {
        Fixed f = new Fixed(100);
        assertEquals(100, f.currentTPS());
        f.adjustTPS(250);
        assertEquals(250, f.currentTPS());
    }

    /** fixed 模式：tps <= 0 的调整被忽略（不是"停发请求"）。 */
    @Test
    void fixedAdjustIgnoresNonPositive() {
        Fixed f = new Fixed(100);
        f.adjustTPS(0);
        assertEquals(100, f.currentTPS(), "tps<=0 应被忽略");
        f.adjustTPS(-5);
        assertEquals(100, f.currentTPS());
    }

    /**
     * fixed 模式：调低 TPS 后**不应突然放出一大波**。
     *
     * <p>桶里按旧速率积压的令牌若一口气放出去，那就是"看起来限速变了、
     * 实际先来一波突发"，压测数据会被这波污染。
     *
     * <p>防线是 burst 上限：{@code refill()} 把 tokens 夹到 burst，
     * 而 burst 随 tps 一起变小。所以从 1000 调到 10 之后，
     * 桶里最多剩 10 个令牌——实测连放行 10 个就停。
     *
     * <p>（判据一度写成"与折算后的结果一样"，于是怎么改实现都绿——
     * 那是 vacuous 的。后来直接测"放行几个"，才问出
     * "到底需不需要折算"，答案是不需要：burst 上限已经挡住了。）
     */
    @Test
    void fixedAdjustDownDoesNotBurst() {
        Fixed f = new Fixed(1000);
        f.adjustTPS(10);

        int granted = 0;
        for (int i = 0; i < 2000; i++) {
            if (f.tryAcquire()) {
                granted++;
            }
        }
        // 上限 10 → 最多放行 10 个（测试跑得极快，几乎补不出新的）。
        assertTrue(granted <= 15,
                "调低 TPS 后不该放出远超新上限的令牌，实放行 " + granted
                + "（上限 10）——说明旧速率积压的令牌没被 burst 上限挡住");
    }
    /**
     * 三个实现都是 {@link Limiter}——引擎只面向接口装配。
     *
     * <p><b>为什么单为这条写测试</b>：阶段 2 把三个类写完了，但它们
     * <b>没有 implements Limiter</b>，而当时没有任何代码"以 Limiter
     * 使用"它们，所以编译期一声不响。直到阶段 4 引擎接线时才炸出
     * "Fixed 无法转换为 Limiter"——一个编译错误在错误的时点出现
     * 比立刻出现贵得多。这条测试把契约钉在类型上：谁再漏 implements，
     * java.cmd test 立刻红。
     *
     * <p>顺带钉住接口契约的行为面：currentTPS 只有 fixed 非 0
     * （引擎就靠它判断"这个限流器是否按请求放行"）。
     */
    @Test
    void allThreeImplementLimiter() {
        Limiter open = new Open();
        Limiter closed = new Closed(4);
        Limiter fixed = new Fixed(30);

        assertEquals(0, open.currentTPS(), "open 不限速");
        assertEquals(0, closed.currentTPS(),
                "closed 是并发上限语义，TPS 不适用——引擎据此避开它");
        assertEquals(30, fixed.currentTPS(), "fixed 报告目标 TPS");
    }
}
