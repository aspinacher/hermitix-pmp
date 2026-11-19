package com.bb_docs.hermitix.mock.server.base;

import groovy.lang.GroovyClassLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 组级在途上限（《平台公共/06》§2.2 的 {@code scriptMaxInflight}）：
 * **配额语义** ≠ 过载语义——超限时**排队等**（不丢、不 503），最终全部完成。
 */
class GroupInflightLimitTest {

    private static Group group(String name, int max) {
        Group g = new Group(name, new GroovyClassLoader(), Path.of(name));
        g.setMaxInflight(max);
        return g;
    }

    @Test
    @DisplayName("超限即阻塞等待：并发 > 上限时排队，且全部最终完成（不丢不 503）")
    void overLimitQueuesAndAllComplete() throws Exception {
        Group g = group("g", 2);
        int n = 6;
        CountDownLatch done = new CountDownLatch(n);
        AtomicInteger concurrent = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();

        for (int i = 0; i < n; i++) {
            new Thread(() -> {
                try {
                    boolean held = g.acquire();
                    try {
                        int now = concurrent.incrementAndGet();
                        peak.accumulateAndGet(now, Math::max);
                        Thread.sleep(40);   // 模拟脚本执行占用
                    } finally {
                        concurrent.decrementAndGet();
                        g.release(held);
                    }
                } catch (InterruptedException e) {
                    failures.incrementAndGet();
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }, "tx-" + i).start();
        }

        assertTrue(done.await(5, TimeUnit.SECONDS), "排队等也应全部完成（不丢）");
        assertEquals(0, failures.get(), "不应有失败");
        assertTrue(peak.get() <= 2, "同时在跑不得超过上限 2，实得峰值 " + peak.get());
        assertEquals(2, peak.get(), "应真的并行到 2（否则测试没并发起来）");
        assertEquals(0, g.getInFlight(), "全部结束后在途应归零（无泄漏）");
    }

    @Test
    @DisplayName("上限 0 = 不限制：acquire 不阻塞、不占槽")
    void zeroMeansUnlimited() {
        Group g = group("g", 0);
        assertFalse(g.acquire(), "不限时没占槽");
        assertFalse(g.acquire(), "再来一个也一样");
        assertEquals(0, g.getInFlight(), "不限路径不应计数");
        g.release(false);   // 与 acquire 的 false 配对：不许弄乱计数
        assertEquals(0, g.getInFlight());
    }

    @Test
    @DisplayName("放大上限后，等待中的请求能立刻被放行（配额随组热改）")
    void raisingLimitReleasesWaiters() throws Exception {
        Group g = group("g", 1);
        CountDownLatch entered = new CountDownLatch(1);
        AtomicInteger passed = new AtomicInteger();

        Thread holder = new Thread(() -> {
            boolean h = g.acquire();
            try {
                entered.countDown();
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                g.release(h);
            }
        });
        holder.start();

        Thread waiter = new Thread(() -> {
            boolean h = g.acquire();   // 此时上限 1 且被占 ⇒ 应阻塞
            try {
                passed.incrementAndGet();
            } finally {
                g.release(h);
            }
        });
        waiter.start();

        assertTrue(entered.await(2, TimeUnit.SECONDS));
        Thread.sleep(80);
        assertEquals(0, passed.get(), "上限 1 且被占时，第二个应还在等");
        g.setMaxInflight(4);           // 放大配额
        waiter.join(2_000);
        assertEquals(1, passed.get(), "放大上限后等待者应被放行");
        holder.join(3_000);
    }

    @Test
    @DisplayName("重复 release 不把计数弄成负数")
    void releaseIsIdiotProof() {
        Group g = group("g", 3);
        for (int i = 0; i < 3; i++) {
            assertTrue(g.acquire());
        }
        assertEquals(3, g.getInFlight());
        g.release(true);
        g.release(true);
        g.release(true);
        assertEquals(0, g.getInFlight());
        g.release(true);   // 多还一次：不许变负
        assertEquals(0, g.getInFlight(), "计数不该被多还一次弄成负数");
    }
}
