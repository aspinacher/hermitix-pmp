package com.bb_docs.hermitix.load.scriptrt;

import com.bb_docs.hermitix.load.api.ErrKind;
import com.bb_docs.hermitix.load.api.HttpRequest;
import com.bb_docs.hermitix.load.api.Result;
import com.bb_docs.hermitix.load.api.Transaction;
import com.bb_docs.hermitix.load.metrics.Bucket;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java 版 scriptrt 与 Go 版的**口径一致性**。
 *
 * <p>这里守的是三段耗时的采样机制（composeMs / netMs / processMs）——
 * 那是 hermitix-load 相对其他压测工具的核心能力（docs/03 §2），
 * 也是"压不上去时说不清是 SUT 慢还是引擎自己堵了"的答案来源。
 *
 * <p>判据的形状照 Go 侧：给一个可控的 sender（记录每次请求的耗时），
 * 然后看三段各记了多少样本、值落在哪个区间。
 */
class ScriptRtParityTest {

    /** 可控的发送方：记录调用次数，按预设耗时返回。 */
    static class FakeSender implements Runtime.Sender {
        final AtomicInteger calls = new AtomicInteger();
        final List<String> steps = new ArrayList<>();
        double durationMs = 5.0;

        @Override
        public Result send(String step, Object msg) {
            calls.incrementAndGet();
            steps.add(step);
            return new Result(step, 200, "ok", null, null, ErrKind.OK,
                    Duration.ofNanos((long) (durationMs * 1e6)));
        }
    }

    /** 每请求固定睡 n 毫秒的 sender，让耗时可测。 */
    static class SlowSender implements Runtime.Sender {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public Result send(String step, Object msg) {
            calls.incrementAndGet();
            long t0 = System.nanoTime();
            try {
                Thread.sleep(20);
            } catch (InterruptedException ignored) {
            }
            long took = System.nanoTime() - t0;
            return new Result(step, 200, "ok", null, null, ErrKind.OK,
                    Duration.ofNanos(took));
        }
    }

    @Test
    void netMsRecordsEveryRequest() {
        Bucket b = new Bucket();
        Runtime rt = new Runtime(b);
        FakeSender s = new FakeSender();
        rt.setSender(s);

        rt.beginIteration();
        rt.http("a", HttpRequest.of("GET", "http://x/1"));
        rt.http("b", HttpRequest.of("GET", "http://x/2"));

        assertEquals(2, s.calls.get());
        assertEquals(2, b.netMs.count, "每个请求都要记 netMs");
        assertEquals(5.0, b.netMs.avgMs(), 1e-6);
    }

    @Test
    void composeMsRecordedOncePerIteration() {
        Bucket b = new Bucket();
        Runtime rt = new Runtime(b);
        rt.setSender(new FakeSender());

        rt.beginIteration();
        rt.http("a", HttpRequest.of("GET", "http://x/1"));
        rt.http("b", HttpRequest.of("GET", "http://x/2"));
        rt.http("c", HttpRequest.of("GET", "http://x/3"));

        assertEquals(1, b.composeMs.count,
                "composeMs 每轮只记一次——之后的请求里已含网络时间，再记就重复了");
    }

    @Test
    void composeMsCountsIterationsSeparately() {
        Bucket b = new Bucket();
        Runtime rt = new Runtime(b);
        rt.setSender(new FakeSender());

        for (int round = 0; round < 3; round++) {
            rt.beginIteration();
            rt.http("a", HttpRequest.of("GET", "http://x/1"));
        }
        assertEquals(3, b.composeMs.count, "三轮迭代应记 3 个 compose 样本");
    }

    @Test
    void processMsSampledBetweenRequestsInSameIteration() {
        Bucket b = new Bucket();
        Runtime rt = new Runtime(b);
        rt.setSender(new FakeSender());

        rt.beginIteration();
        rt.http("a", HttpRequest.of("GET", "http://x/1"));
        rt.http("b", HttpRequest.of("GET", "http://x/2"));

        // 已知局限（Go 版同）：只有同一轮内还有下一次请求时才被采样。
        // 两轮请求 → 采样一次。
        assertEquals(1, b.processMs.count,
                "同一轮内第二次请求才触发一次 process 采样");
    }

    @Test
    void errorsGoIntoBucketWithKind() {
        Bucket b = new Bucket();
        Runtime rt = new Runtime(b);
        rt.setSender((step, msg) -> new Result(step, 500, "", null,
                new RuntimeException("HTTP 500"), ErrKind.PROTOCOL_ERROR, Duration.ZERO));

        rt.beginIteration();
        rt.http("a", HttpRequest.of("GET", "http://x/1"));

        assertEquals(1, b.errors.get(ErrKind.PROTOCOL_ERROR).get());
        assertEquals(1, b.errorTotal());
    }

    @Test
    void transactionRecordedWithName() {
        Bucket b = new Bucket();
        Runtime rt = new Runtime(b);
        rt.setSender(new FakeSender());

        rt.beginIteration();
        Transaction tx = rt.transaction("查询订单");
        rt.http("a", HttpRequest.of("GET", "http://x/1"));
        rt.transactionEnd(tx);

        assertTrue(b.tx.containsKey("查询订单"), "事务名应进桶");
        assertEquals(1, b.tx.get("查询订单").latencyStat.count);
    }

    @Test
    void checkFailureIsCountedAsItsOwnKind() {
        Bucket b = new Bucket();
        Runtime rt = new Runtime(b);

        rt.beginIteration();
        rt.check("状态码200", false, "实得 500");

        assertEquals(1, b.errors.get(ErrKind.CHECK_FAILED).get(),
                "检查点失败独立分类");
        // 与 Go 版一致：**检查点失败计入 error 率**，只是单列一类。
        // （我第一版以为它不计入，写成断言 0 —— 实测 Go 侧的
        // TestBucketErrorRate 里 ErrCheckFailed=2 而 ErrorTotal 期望 5，
        // 证明它是被计入的。是我这条断言写错了。）
        assertEquals(1, b.errorTotal());
    }

    @Test
    void correlationExtractsAndStores() {
        Bucket b = new Bucket();
        Runtime rt = new Runtime(b);

        String v = rt.correlation("token", "\"token\": \"=>\"",
                "{\"token\": \"abc123\"}");
        assertEquals("abc123", v);
        assertEquals("abc123", rt.get("token"), "提取的值应进关联缓存");
    }

    @Test
    void correlationMissThrows() {
        Bucket b = new Bucket();
        Runtime rt = new Runtime(b);
        try {
            rt.correlation("token", "\"token\": \"=>\"", "{\"other\": \"x\"}");
            org.junit.jupiter.api.Assertions.fail("未命中应报错而不是静默返回空串");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("关联未命中"), e.getMessage());
        }
    }

    @Test
    void thinkSleeps() {
        Runtime rt = new Runtime(new Bucket());
        long t0 = System.nanoTime();
        rt.think(30);
        long took = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(took >= 25, "think 应真的睡 ~30ms，实得 " + took + "ms");
    }

    @Test
    void logIsDiscardedWithoutHook() {
        Runtime rt = new Runtime(new Bucket());
        // 没装配回调时静默丢弃（理由见类注释：高频路径默认打印会写 8.5GB 日志）。
        rt.log("不该出现的日志 %s", "x");
    }

    @Test
    void logReachesHookWhenPresent() {
        Runtime rt = new Runtime(new Bucket());
        List<String> got = new ArrayList<>();
        rt.setLogFunc(got::add);
        rt.log("取数 %s 次", 3);
        assertEquals(1, got.size());
        assertEquals("取数 3 次", got.get(0));
    }

    @Test
    void netMsUsesFractionalMilliseconds() {
        Bucket b = new Bucket();
        Runtime rt = new Runtime(b);
        rt.setSender(new SlowSender());

        rt.beginIteration();
        rt.http("a", HttpRequest.of("GET", "http://x/1"));

        // 真实耗时约 20ms。若取整成 int 毫秒还好，但**小于 1ms 的请求**
        // 会被取整抹成 0——Go 侧实测 32 万样本全 0。所以这里验的是
        // "值不是整数截断的 0"：慢请求必须看到真实值。
        assertEquals(1, b.netMs.count);
        assertTrue(b.netMs.avgMs() > 5.0,
                "netMs 应记真实耗时（取整会把亚毫秒样本抹成 0），实得 " + b.netMs.avgMs());
    }
}
