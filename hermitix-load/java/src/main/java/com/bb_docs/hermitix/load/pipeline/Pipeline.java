package com.bb_docs.hermitix.load.pipeline;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 三段流水线：报文组装与发送拆到不同线程池，CPU 段与 IO 段互不挤占。
 *
 * <p>这是 hermitix-load 相对其它压测工具的核心架构主张（docs/03 §4）——
 * “一个虚拟用户 = 一个线程跑完一段”的传统模型里，脚本里加一段重计算
 * 会把网络等待一起拖住，于是 {@code composeMs} 与 {@code netMs} 混在
 * 一起，压不上去时说不清是 SUT 慢还是引擎自己堵了。
 *
 * <p>本类是 Go 版 {@code internal/pipeline.Pipeline} 的 Java 对应，
 * 关键语义逐条对齐：
 * <ul>
 *   <li><b>只起发送段工人</b>、组装段按需（每个虚拟用户的迭代是串行的，
 *       起满反而空转）。<b>注意</b>：Go 的 {@code pipeline.New} 同样是
 *       只 for-loop 起 SendWorkers，它的 {@code Config.ComposeWorkers}
 *       配了却从未用于起工人——所以"三段流水线"的实际形态是
 *       "发送段独立线程池 + 组装/处理段在虚拟用户线程上"。Java 侧
 *       照同一形态实现，不擅自多起一个池（那会让两版的并发模型不同）；</li>
 *   <li><b>有界队列</b>：队列满时阻塞生产者而不是丢弃——丢请求等于丢指标，
 *       报表会无缘无故少一批数据；</li>
 *   <li><b>停止 = 排干队列后退出</b>：强行丢弃在途请求会让那批虚拟用户
 *       永久等不到响应，报表出现无解释的缺口；</li>
 *   <li><b>等待表按 (userID, callID) 配对</b>：不同用户的 callID 都从 1
 *       起算，只按 callID 配会互相拿错响应；</li>
 *   <li><b>流控在进入发送队列之前生效</b>，且只对 fixed 模式
 *       （{@code currentTPS()>0}）：closed 的信号量没有 Release，
 *       按请求 Acquire 一次就会在 users 个请求之后永久阻塞。</li>
 * </ul>
 */
public final class Pipeline {

    /** 停止后等待在途响应的宽限（毫秒）。 */
    private static final long DRAIN_GRACE_MS = 5000;

    /** 队列空时工人的轮询间隔（毫秒）：不能无限阻塞，否则停止信号没人理。 */
    private static final long IDLE_POLL_MS = 200;

    /** 一次迭代内第几次调用 + 用户号 = 等待点。 */
    public record WaiterKey(int userId, long callId) {
    }

    /** 流水线中流转的请求包。 */
    public static final class Request {
        public final String step;
        /** 组装段产出、发送段消费的报文内容（Map 或 HttpRequest，按驱动解释）。 */
        public final Object payload;
        public final int userId;
        public final long callId;
        /** 本段脚本开始执行的时刻（纳秒）——composeMs 的诊断来源。 */
        public final long composeStartNanos;

        public Request(String step, Object payload, int userId, long callId,
                       long composeStartNanos) {
            this.step = step;
            this.payload = payload;
            this.userId = userId;
            this.callId = callId;
            this.composeStartNanos = composeStartNanos;
        }
    }

    /** 对应一次 api.http() 的返回。 */
    public static final class Response {
        public final int userId;
        public final long callId;
        /** 发送段的产出：Result（成功）或 Throwable（失败）。 */
        public final Object result;
        public final Throwable err;
        /**
         * 发送段的起止。**由流水线写入，不信任发送器自己填**——
         * 漏填就是静默的 0，而那与"真的没有网络耗时"在报表上一模一样
         * （Go 在 Request.ComposeStart 上记过这条教训）。所以这两个字段
         * 可变，doOne 里统一覆盖。
         */
        public long sendStartNanos;
        public long sendEndNanos;

        public Response(int userId, long callId, Object result, Throwable err,
                        long sendStartNanos, long sendEndNanos) {
            this.userId = userId;
            this.callId = callId;
            this.result = result;
            this.err = err;
            this.sendStartNanos = sendStartNanos;
            this.sendEndNanos = sendEndNanos;
        }

        /** 净网络耗时（毫秒）。 */
        public double netMs() {
            return (sendEndNanos - sendStartNanos) / 1e6;
        }
    }

    /** 发送段的抽象。实现必须能并发调用（多工人同时用）。 */
    public interface Sender {
        Response send(Request r);
    }

    private final int sendWorkers;
    private final BlockingQueue<Request> reqQ;
    /** 在途调用的等待点表。 */
    private final ConcurrentHashMap<WaiterKey, BlockingQueue<Response>> waiters =
            new ConcurrentHashMap<>();
    private final Sender sender;
    /** 速率维度的流控。 */
    private final com.bb_docs.hermitix.load.throttle.Limiter limiter;

    private volatile boolean stopped;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final List<Thread> workers = new ArrayList<>();

    /**
     * 装配流水线并启动发送段工人。
     *
     * @param limiter 流控器；null 表示不限速。只对 {@code currentTPS()>0}
     *                （fixed）Acquire，理由见类注释。
     */
    public Pipeline(int sendWorkers, int queueRequest, Sender sender,
                    com.bb_docs.hermitix.load.throttle.Limiter limiter) {
        this.sendWorkers = sendWorkers > 0 ? sendWorkers : 8;
        this.reqQ = new ArrayBlockingQueue<>(queueRequest > 0 ? queueRequest : 4096);
        this.sender = sender;
        this.limiter = limiter;
        for (int i = 0; i < this.sendWorkers; i++) {
            Thread t = new Thread(this::sendLoop, "send-worker-" + i);
            t.setDaemon(true);
            workers.add(t);
            t.start();
        }
    }

    /**
     * 把一次 api.http() 的请求交给发送段，并阻塞等待响应。
     *
     * <p>这就是流水线的分段点：调用方（组装/处理段）在此挂起，发送段在
     * 另一个线程里完成 I/O，响应经等待表回到这里继续执行。
     */
    public Response submit(Request r) {
        if (stopped) {
            return stopped(r);
        }
        // 流控在"进入发送队列之前"生效,而不是在 api.http() 入口——
        // 否则 fixed 模式限的是脚本执行次数而非请求数。
        // 只对 fixed Acquire:closed 的信号量无 Release,按请求取会永久阻塞。
        if (limiter != null && limiter.currentTPS() > 0) {
            limiter.acquire();
        }

        WaiterKey key = new WaiterKey(r.userId, r.callId);
        BlockingQueue<Response> q = waiters.computeIfAbsent(key,
                k -> new ArrayBlockingQueue<>(1));
        try {
            // 阻塞入队(队列满 = 背压),不丢弃。
            reqQ.put(r);
            return await(r, q);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return stopped(r);
        } finally {
            // 无论成败都要反登记:留在表里就是泄漏(Go 侧同一条断言)。
            waiters.remove(key);
        }
    }

    /**
     * 等待本调用的响应。
     *
     * <p>已入队的请求仍会被发送段排干，所以停止信号一到不能立即判失败；
     * 但工人可能已经退出（队列空时收到停止就收工），那种情况下再等下去
     * 会永久挂起——给一个宽限。
     */
    private Response await(Request r, BlockingQueue<Response> q) {
        long deadline = System.currentTimeMillis() + DRAIN_GRACE_MS;
        while (true) {
            if (stopped && reqQ.isEmpty()) {
                // 没有工人会来取它了
                return stopped(r);
            }
            try {
                Response res = q.poll(50, TimeUnit.MILLISECONDS);
                if (res != null) {
                    return res;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return stopped(r);
            }
            if (System.currentTimeMillis() > deadline) {
                return stopped(r);
            }
        }
    }

    /** 发送段工人的主循环。 */
    private void sendLoop() {
        while (true) {
            Request r = reqQ.poll();
            if (r == null) {
                // 队列空了:未停止则等等新请求,已停止则收工。
                if (stopped) {
                    return;
                }
                try {
                    r = reqQ.poll(IDLE_POLL_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    return;
                }
                if (r == null) {
                    if (stopped) {
                        return;
                    }
                    continue;
                }
            }
            doOne(r);
            // 队列非空时无论是否已停止都要处理完(排干语义)。
            if (stopped && reqQ.isEmpty()) {
                return;
            }
        }
    }

    private void doOne(Request r) {
        inFlight.incrementAndGet();
        long sendStart = System.nanoTime();
        Response res;
        try {
            res = sender.send(r);
        } catch (RuntimeException e) {
            res = new Response(r.userId, r.callId, null, e, 0, 0);
        }
        if (res == null) {
            res = new Response(r.userId, r.callId, null,
                    new IllegalStateException("发送器返回了 null 响应"), 0, 0);
        }
        // 计时以流水线的测量为准(Go 的 doOne 同样是 res.SendEnd = time.Now())：
        // netMs 是"发送段的真实耗时",不该依赖每个发送器自觉填对。
        long sendEnd = System.nanoTime();
        res.sendStartNanos = sendStart;
        res.sendEndNanos = sendEnd;
        inFlight.decrementAndGet();
        BlockingQueue<Response> q = waiters.get(new WaiterKey(r.userId, r.callId));
        if (q != null) {
            // 对方已超时离开时不补救:发送段的工作已完成,不会有人永久挂起。
            q.offer(res);
        }
    }

    /**
     * 停止流水线。<b>排干队列后工人才退出</b>，在途请求不被中断。
     */
    public void stop() {
        stopped = true;
        for (Thread t : workers) {
            try {
                t.join(DRAIN_GRACE_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    public boolean isStopped() {
        return stopped;
    }

    /** 请求队列深度 + 在途数（引擎健康度：诊断"是 SUT 慢还是引擎堵了"）。 */
    public int[] queueDepths() {
        return new int[]{reqQ.size(), inFlight.get()};
    }

    /** 等待表中的在途调用数（诊断用；正常收尾应为 0）。 */
    public int waiterCount() {
        return waiters.size();
    }

    private Response stopped(Request r) {
        return new Response(r.userId, r.callId, null,
                new IllegalStateException("流水线已停止"),
                System.nanoTime(), System.nanoTime());
    }
}