package com.bb_docs.hermitix.load.pipeline;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 三段流水线的语义一致性测试。
 *
 * <p>判据逐条来自 Go 侧 {@code internal/pipeline/pipeline_test.go}——
 * 流水线是本项目"CPU 段与 IO 段互不挤占"这一核心架构主张的载体，
 * 它的语义漂了，三段耗时的诊断结论就全不可信。
 *
 * <p>几条守得最紧的：
 * <ol>
 *   <li>等待表按 <b>(userID, callID)</b> 配对——不同用户的 callID 都从 1
 *       起算，只按 callID 配会互相拿错响应（Go 有专门的回归测试）；</li>
 *   <li>停止是<b>排干</b>语义：在途请求必须能完成，不能被强行中断；</li>
 *   <li>队列满时<b>阻塞</b>而不是丢弃（丢请求等于丢指标）；</li>
 *   <li>流控只在 fixed 模式按请求 Acquire——closed 的信号量无 Release，
 *       按请求取会在 users 个请求之后永久阻塞。</li>
 * </ol>
 */
class PipelineParityTest {

    /** 计数 + 可选延迟的假发送器。 */
    private static final class FakeSender implements Pipeline.Sender {
        final AtomicInteger calls = new AtomicInteger();
        final long delayMs;
        volatile boolean slow;

        FakeSender(long delayMs) {
            this.delayMs = delayMs;
        }

        @Override
        public Pipeline.Response send(Pipeline.Request r) {
            calls.incrementAndGet();
            if (slow) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            // 刻意**不填**计时（传 0/0）：netMs 必须由流水线自己测量。
            // 依赖发送器自觉填的话，漏填就是静默的 0——而那与"真的没有
            // 网络耗时"在报表上一模一样（这条测试就是这么抓出实现 bug 的：
            // 第一版 doOne 信任了发送器的值，于是 netMs 恒为 0）。
            return new Pipeline.Response(r.userId, r.callId,
                    "回执-" + r.userId + "-" + r.callId, null, 0, 0);
        }
    }

    private static Pipeline newPipe(Pipeline.Sender s) {
        return new Pipeline(8, 64, s, null);
    }

    private static Pipeline.Request req(int uid, long call, String step) {
        return new Pipeline.Request(step, "payload-" + uid, uid, call,
                System.nanoTime());
    }

    /** 并发提交多个 (userID, callID)，每个都必须拿到自己的响应。 */
    @Test
    void submitReturnsMatchingResponse() throws Exception {
        Pipeline p = newPipe(new FakeSender(0));
        try {
            int users = 10, calls = 5;
            CountDownLatch done = new CountDownLatch(users * calls);
            AtomicInteger wrong = new AtomicInteger();
            for (int uid = 1; uid <= users; uid++) {
                for (long c = 1; c <= calls; c++) {
                    final int u = uid;
                    final long cc = c;
                    new Thread(() -> {
                        try {
                            Pipeline.Response res = p.submit(req(u, cc, "步骤"));
                            if (res.err != null || res.userId != u || res.callId != cc) {
                                wrong.incrementAndGet();
                            }
                        } finally {
                            done.countDown();
                        }
                    }).start();
                }
            }
            assertTrue(done.await(30, TimeUnit.SECONDS), "全部提交应在 30 秒内完成");
            assertEquals(0, wrong.get(), "有响应串号或失败");
            assertEquals(0, p.waiterCount(),
                    "全部完成后等待表应清零（泄漏了）");
        } finally {
            p.stop();
        }
    }

    /**
     * 不同用户的同一个 callID 不能互相拿错响应。
     *
     * <p>Go 侧有专门的回归测试：若等待表只按 callID 存，
     * 不同用户的第 1 次调用会串号。
     */
    @Test
    void sameCallIdAcrossUsersDoesNotCross() throws Exception {
        Pipeline p = newPipe(new FakeSender(5));
        try {
            int users = 16;
            CountDownLatch done = new CountDownLatch(users);
            AtomicInteger crossed = new AtomicInteger();
            for (int uid = 1; uid <= users; uid++) {
                final int u = uid;
                new Thread(() -> {
                    try {
                        // 所有人都是 callID=1
                        Pipeline.Response res = p.submit(req(u, 1, "同一序号"));
                        if (res.userId != u) {
                            crossed.incrementAndGet();
                        }
                    } finally {
                        done.countDown();
                    }
                }).start();
            }
            assertTrue(done.await(30, TimeUnit.SECONDS));
            assertEquals(0, crossed.get(), "有用户拿到了别人的响应");
        } finally {
            p.stop();
        }
    }

    /** 停止后提交应返回错误而非永久阻塞。 */
    @Test
    void submitAfterStopReturnsError() {
        Pipeline p = newPipe(new FakeSender(0));
        p.stop();
        long t0 = System.nanoTime();
        Pipeline.Response res = p.submit(req(1, 1, "x"));
        double elapsedMs = (System.nanoTime() - t0) / 1e6;

        assertNotNull(res.err, "停止后提交应有错误");
        assertTrue(elapsedMs < 3000, "不能永久阻塞，实耗 " + elapsedMs + "ms");
        assertEquals(0, p.waiterCount(), "停止路径应反登记等待者");
    }

    /**
     * <b>停止不中断在途请求</b>：提交若干个后立刻 stop，
     * 那些请求应被允许完成（排干语义）。
     */
    @Test
    void stopWaitsForInFlight() throws Exception {
        FakeSender send = new FakeSender(30);
        send.slow = true;
        Pipeline p = newPipe(send);

        int n = 5;
        CountDownLatch done = new CountDownLatch(n);
        AtomicInteger ok = new AtomicInteger();
        for (int i = 0; i < n; i++) {
            final int uid = i + 1;
            new Thread(() -> {
                try {
                    Pipeline.Response res = p.submit(req(uid, 1, "在途"));
                    if (res.err == null) {
                        ok.incrementAndGet();
                    }
                } finally {
                    done.countDown();
                }
            }).start();
        }
        Thread.sleep(10); // 让请求进入发送段
        p.stop();
        assertTrue(done.await(30, TimeUnit.SECONDS), "在途请求应在宽限内完成");

        assertEquals(n, ok.get(),
                "stop 不应中断在途请求，实际完成 " + ok.get() + "/" + n);
        assertEquals(n, send.calls.get(),
                "发送器应被调 " + n + " 次，实得 " + send.calls.get());
    }

    /**
     * 并发吞吐：8 个工人 + 2ms 延迟，500 个请求应远快于串行。
     *
     * <p>串行是 500×2ms = 1 秒；这条守的是"发送段真的是并发的"。
     */
    @Test
    void concurrentThroughput() throws Exception {
        FakeSender send = new FakeSender(2);
        send.slow = true;
        Pipeline p = newPipe(send);
        try {
            int total = 500;
            CountDownLatch done = new CountDownLatch(total);
            long t0 = System.nanoTime();
            for (int i = 0; i < total; i++) {
                final int n = i;
                new Thread(() -> {
                    try {
                        p.submit(req(n % 50, n + 1, "并发"));
                    } finally {
                        done.countDown();
                    }
                }).start();
            }
            assertTrue(done.await(60, TimeUnit.SECONDS));
            double elapsedMs = (System.nanoTime() - t0) / 1e6;
            assertEquals(total, send.calls.get(), "请求数对不上");
            assertTrue(elapsedMs < 3000,
                    "并发发送未生效：500 个 2ms 请求耗 " + elapsedMs + "ms");
        } finally {
            p.stop();
        }
    }

    /**
     * 队列深度可观测：滞后发送器下应看到排队或在途。
     *
     * <p>这是"是 SUT 慢还是引擎自己堵了"的诊断依据（docs/05 §6）。
     */
    @Test
    void queueDepthReported() throws Exception {
        FakeSender send = new FakeSender(20);
        send.slow = true;
        Pipeline p = newPipe(send);
        try {
            CountDownLatch done = new CountDownLatch(40);
            for (int i = 0; i < 40; i++) {
                final int n = i;
                new Thread(() -> {
                    try {
                        p.submit(req(n, 1, "堆积"));
                    } finally {
                        done.countDown();
                    }
                }).start();
            }
            Thread.sleep(10); // 让一些请求堆积
            int[] d = p.queueDepths();
            assertTrue(d[0] + d[1] > 0,
                    "有滞后发送器时应观察到排队或在途，实得 queue=" + d[0]
                            + " inFlight=" + d[1]);
            done.await(30, TimeUnit.SECONDS);
        } finally {
            p.stop();
        }
    }

    /**
     * <b>流控只在 fixed 模式按请求 Acquire</b>。
     *
     * <p>closed 的信号量没有 Release：按请求 Acquire 会在 users 个请求
     * 之后永久阻塞（Go 侧记过这条死锁）。
     */
    @Test
    void closedModeLimiterIsNotAcquiredPerRequest() throws Exception {
        FakeSender send = new FakeSender(0);
        // closed(2):容量 2 且无 Release。若流水线按请求取,第 3 个请求就挂死。
        com.bb_docs.hermitix.load.throttle.Closed closed = new com.bb_docs.hermitix.load.throttle.Closed(2);
        Pipeline p = new Pipeline(4, 64, send, closed);
        try {
            CountDownLatch done = new CountDownLatch(10);
            for (int i = 0; i < 10; i++) {
                final int n = i;
                new Thread(() -> {
                    try {
                        p.submit(req(n + 1, 1, "closed"));
                    } finally {
                        done.countDown();
                    }
                }).start();
            }
            assertTrue(done.await(20, TimeUnit.SECONDS),
                    "closed 模式按请求 Acquire 会死锁——10 个请求没跑完");
            assertEquals(10, send.calls.get(), "closed 不该拦截请求");
        } finally {
            p.stop();
        }
    }

    /** fixed 模式下流控真的按请求生效（有 currentTPS>0 才 Acquire）。 */
    @Test
    void fixedModeLimiterThrottlesRequests() throws Exception {
        FakeSender send = new FakeSender(0);
        com.bb_docs.hermitix.load.throttle.Fixed fixed = new com.bb_docs.hermitix.load.throttle.Fixed(20);
        Pipeline p = new Pipeline(8, 64, send, fixed);
        try {
            // 40 个令牌在 20 TPS 下至少要 0.9 秒(桶初始满 20)
            int n = 40;
            CountDownLatch done = new CountDownLatch(n);
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) {
                final int k = i;
                new Thread(() -> {
                    try {
                        p.submit(req(k + 1, 1, "限速"));
                    } finally {
                        done.countDown();
                    }
                }).start();
            }
            assertTrue(done.await(30, TimeUnit.SECONDS));
            double elapsedSec = (System.nanoTime() - t0) / 1e9;
            assertTrue(elapsedSec >= 0.9,
                    "40 个请求在 20 TPS 下至少要 0.9 秒，实得 " + elapsedSec + "s");
        } finally {
            p.stop();
        }
    }

    /** 发送器抛异常时不留空白：必须变成带错误的响应。 */
    @Test
    void senderExceptionBecomesErrorResponse() {
        Pipeline p = new Pipeline(2, 16, r -> {
            throw new IllegalStateException("发送器炸了");
        }, null);
        try {
            Pipeline.Response res = p.submit(req(1, 1, "异常"));
            assertNotNull(res.err, "发送器异常必须变成错误响应");
            assertTrue(res.err.getMessage().contains("发送器炸了"));
        } finally {
            p.stop();
        }
    }

    /**
     * <b>netMs 由流水线自己测量</b>，不依赖发送器填。
     *
     * <p>上面的 FakeSender 刻意传 0/0 的计时——若 doOne 信任发送器的值，
     * 这条就会拿到 0.0ms（第一版实现正是如此）。netMs 是三段耗时里
     * 最常看的一项（它回答"是不是 SUT 慢"），恒为 0 会让整个诊断失效。
     */
    @Test
    void responseTimingIsMeasuredByPipelineNotSender() throws Exception {
        FakeSender send = new FakeSender(15);
        send.slow = true;
        Pipeline p = newPipe(send);
        try {
            Pipeline.Response res = p.submit(req(1, 1, "计时"));
            assertTrue(res.netMs() >= 10,
                    "netMs 应由流水线测量出真实耗时，实得 " + res.netMs() + "ms");
            assertTrue(res.sendStartNanos > 0 && res.sendEndNanos > 0,
                    "计时字段不该是 0（说明没被流水线覆盖）");
        } finally {
            p.stop();
        }
    }

    /** 停止是幂等的（收尾路径可能调两次）。 */
    @Test
    void stopIsIdempotent() {
        Pipeline p = newPipe(new FakeSender(0));
        p.stop();
        p.stop();
        assertTrue(p.isStopped());
    }
}
