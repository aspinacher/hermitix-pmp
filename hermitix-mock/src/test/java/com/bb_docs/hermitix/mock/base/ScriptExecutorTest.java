package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 脚本执行器：完成回调与**超时回调**。
 *
 * <p>超时此前只 interrupt 线程、从不回调 ⇒ 忽略中断的脚本（纯自旋）既不回响应、
 * 又永久钉死线程。此处断言超时也会回 onError。
 */
class ScriptExecutorTest {

    /** 测试替身：execute 可自定义行为（Transaction.execute 可覆盖）。 */
    private static class TestTx extends Transaction {
        private final Runnable action;

        TestTx(Runnable action) {
            this(action, null);
        }

        /** 带组的构造（组级闸测试用）。 */
        TestTx(Runnable action, Group group) {
            super(group, "t", null, "m", "e", null, null, null, null, null);
            this.action = action;
        }

        @Override
        public void execute(RequestContext request, ResponseContext response) {
            action.run();
        }
    }

    private static RequestContext req() {
        return new HttpSampleRequest();
    }

    /** 最小 RequestContext 实现（本测试只透传，不被读取）。 */
    private static class HttpSampleRequest implements RequestContext {
        public byte[] getPayload() { return new byte[0]; }
        public String getPayloadText() { return ""; }
        public java.util.Map<String, java.util.List<String>> getHeaders() { return java.util.Map.of(); }
        public java.util.Map<String, java.util.List<String>> getQueryParams() { return java.util.Map.of(); }
        public java.util.Map<String, String> getPathParams() { return java.util.Map.of(); }
        public String getClientIp() { return "test"; }
        public long getTimestamp() { return 0; }
        public String getProtocol() { return "test"; }
        public void setAttribute(String key, Object value) { }
        public Object getAttribute(String key) { return null; }
        public boolean hasAttribute(String key) { return false; }
        public void removeAttribute(String key) { }
    }

    private static ResponseContext resp() {
        return new com.bb_docs.hermitix.mock.server.http.HttpResponseContext();
    }

    @Test
    @DisplayName("正常完成：回调 onComplete，不回调 onError")
    void completesNormally() throws Exception {
        ScriptExecutor exec = new ScriptExecutor(1, 10, 5000);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> err = new AtomicReference<>();

        exec.submit(new TestTx(() -> { /* 立即返回 */ }), req(), resp(), "t",
            r -> done.countDown(), err::set);

        assertTrue(done.await(2, TimeUnit.SECONDS), "应立即完成");
        assertNull(err.get(), "不应回调错误");
        exec.shutdown();
    }

    @Test
    @DisplayName("超时：忽略中断的脚本也会回调 onError（此前只 interrupt、不回调）")
    void timeoutInvokesOnError() throws Exception {
        ScriptExecutor exec = new ScriptExecutor(1, 10, 200);
        CountDownLatch errLatch = new CountDownLatch(1);
        AtomicReference<String> errMsg = new AtomicReference<>();
        AtomicReference<ResponseContext> completed = new AtomicReference<>();

        // 模拟「忽略中断」的脚本：吞掉 InterruptedException，自旋到 deadline
        Runnable spin = () -> {
            long deadline = System.currentTimeMillis() + 1500;
            while (System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ignored) {
                    // 故意吞掉：模拟无法被中断的脚本
                }
            }
        };

        exec.submit(new TestTx(spin), req(), resp(), "spin",
            completed::set, reason -> { errMsg.set(reason); errLatch.countDown(); });

        assertTrue(errLatch.await(1500, TimeUnit.MILLISECONDS),
            "超时应回调 onError（客户端不能无限等待）");
        assertNull(completed.get(), "超时后不应再回调 onComplete");
        assertTrue(errMsg.get().contains("超时"), "错误信息应说明超时: " + errMsg.get());
        exec.shutdown();
    }

    @Test
    @DisplayName("高并发提交：不再每请求新起看门狗线程（常驻线程数不随 TPS 增长）")
    void noPerRequestWatchdogThreads() throws Exception {
        // 超时设 60s：旧实现会为每次提交留下一个睡眠中的 stub-script-watchdog 线程，
        // 500 次提交即 500 个常驻线程——这正是高 TPS 下的头号杀手。
        ScriptExecutor exec = new ScriptExecutor(4, 10_000, 60_000);
        int n = 500;
        CountDownLatch done = new CountDownLatch(n);
        AtomicInteger errors = new AtomicInteger();

        for (int i = 0; i < n; i++) {
            exec.submit(new TestTx(() -> { /* 立即返回 */ }), req(), resp(), "t",
                r -> done.countDown(),
                e -> { errors.incrementAndGet(); done.countDown(); });
        }
        assertTrue(done.await(10, TimeUnit.SECONDS), "500 次执行应快速完成");
        assertEquals(0, errors.get(), "不应有执行失败");

        long watchdogs = Thread.getAllStackTraces().keySet().stream()
            .filter(t -> t.getName().startsWith("stub-script-watchdog")).count();
        assertEquals(0, watchdogs, "不应存在每请求看门狗线程");

        // 业务池（4）+ 共享超时调度器（1）≈ 5，远小于提交数——线程数与提交数解耦
        long stubThreads = Thread.getAllStackTraces().keySet().stream()
            .filter(t -> t.getName().startsWith("stub-script")).count();
        assertTrue(stubThreads <= 16, "线程数应与提交数无关，实际: " + stubThreads);
        exec.shutdown();
    }

    @Test
    @DisplayName("applyLimits：线程数运行期热改（扩/缩/下限 1）——缩容不打断在途")
    void applyLimitsResizesAtRuntime() {
        ScriptExecutor exec = new ScriptExecutor(4, 100, 30_000);
        try {
            assertEquals(4, exec.currentThreads());
            exec.applyLimits(16, 30_000);
            assertEquals(16, exec.currentThreads(), "应能运行期**扩**");
            exec.applyLimits(2, 5_000);
            assertEquals(2, exec.currentThreads(), "应能运行期**缩**");
            exec.applyLimits(0, 5_000);
            assertEquals(1, exec.currentThreads(), "0 非法 → 兜到下限 1");
        } finally {
            exec.shutdown();
        }
    }

    /**
     * **接线证明**：{@link ScriptExecutor#submit} 真的过组级在途闸（《06》§2.2）。
     *
     * <p>组上限 1 + 脚本睡 200ms：两个请求同时提交 ⇒ 第二个必须**排队等**（不得并发执行）。
     * 只验「闸被接上了」这一件事——配额本身语义由 {@code GroupInflightLimitTest} 覆盖。
     */
    @Test
    @DisplayName("submit 走组级闸：组上限 1 时同组请求被串行化（不并发执行）")
    void submitPassesThroughGroupGate() throws Exception {
        Group g = new Group("g", null, java.nio.file.Path.of("g"));
        g.setMaxInflight(1);
        java.util.concurrent.atomic.AtomicInteger concurrent =
            new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger peak =
            new java.util.concurrent.atomic.AtomicInteger();
        TestTx slow = new TestTx(() -> {
            int now = concurrent.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            concurrent.decrementAndGet();
        }, g);

        ScriptExecutor exec = new ScriptExecutor(4, 100, 5_000);
        CountDownLatch done = new CountDownLatch(2);
        for (int i = 0; i < 2; i++) {
            exec.submit(slow, req(), resp(), "t", r -> done.countDown(), e -> done.countDown());
        }
        assertTrue(done.await(5, TimeUnit.SECONDS), "两个请求都应完成");
        assertEquals(1, peak.get(), "组上限 1 ⇒ 同组不得并发执行，实得峰值 " + peak.get());
        assertEquals(0, g.getInFlight(), "结束后组在途应归零（无泄漏）");
        exec.shutdown();
    }

    @Test
    @DisplayName("组为 null 时不炸：照常执行、不限流")
    void nullGroupStillWorks() throws Exception {
        ScriptExecutor exec = new ScriptExecutor(1, 10, 5000);
        CountDownLatch done = new CountDownLatch(1);
        exec.submit(new TestTx(() -> { }), req(), resp(), "t", r -> done.countDown(), e -> done.countDown());
        assertTrue(done.await(2, TimeUnit.SECONDS), "无组的交易也应照常执行");
        exec.shutdown();
    }

    /**
     * **排队等待不许吃掉「脚本执行超时」**（《06》§5-4b，2026-11-07 修复）。
     *
     * <p>修复前 `timeoutTask` 在 {@code gate.acquire()} 之前排，于是排队时间也算进
     * `scriptTimeoutMs`——配了 `scriptMaxInflight` 的组，第 3 个并发请求会因
     * 「排队 2.4s + 脚本 1.2s > 超时 3s」而 500，比不加闸更糟。
     * 真进程实测：修复前 4 并发 **0 个 200**，修复后 **3 个 200**。
     *
     * <p>这里用「闸上限 1 + 脚本 300ms + 超时 400ms」钉住：
     * 第二个请求排队 ~300ms 后拿槽，脚本再 300ms ⇒ 总 ~600ms > 400ms；
     * 若排队算进执行超时，它会被误杀（回错）；修复后它应由**排队超时**管（阈值同为
     * 400ms 但计的是排队本身 300ms < 400ms）⇒ **两个请求都该成功**。
     */
    @Test
    @DisplayName("排队不吃脚本执行超时：闸上限 1 时两请求都完成（修复前第二个被误杀）")
    void queueingDoesNotConsumeScriptTimeout() throws Exception {
        Group gate = new Group("gate-q", null, java.nio.file.Path.of("gate-q"));
        gate.setMaxInflight(1);
        // TestTx 的构造器第一个参数是 group
        ScriptExecutor exec = new ScriptExecutor(2, 100, 400);
        CountDownLatch done = new CountDownLatch(2);
        java.util.concurrent.atomic.AtomicInteger errors = new java.util.concurrent.atomic.AtomicInteger();
        Runnable body = () -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        for (int i = 0; i < 2; i++) {
            exec.submit(new TestTx(body, gate), req(), resp(), "q",
                r -> done.countDown(),
                e -> { errors.incrementAndGet(); done.countDown(); });
        }
        assertTrue(done.await(5, TimeUnit.SECONDS), "两个请求都应完成（第二个排队 ~300ms 后拿槽）");
        assertEquals(0, errors.get(),
            "排队 300ms < 超时 400ms，不该被误杀（若这里失败，就是「排队算进执行超时」的回归信号）");
        exec.shutdown();
    }
}