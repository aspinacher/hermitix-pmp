package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import io.netty.util.concurrent.DefaultThreadFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 脚本执行器：将 Groovy 交易脚本从 Netty 事件线程卸载到独立线程池。
 *
 * <p>动机：真实挡板交易响应时间长短不一（查库/调下游/延迟模拟），同步执行会把
 * worker 事件线程占满，拖垮同进程其他连接的编解码。异步化后事件线程只做
 * 编解码与提交，脚本在业务线程池执行完毕再回写。
 *
 * <p>线程模型：
 * <ul>
 *   <li>核心池按 CPU 配置（默认 max(4, CPU/2)），队列容量可配（默认 1000）</li>
 *   <li>队列满 → 拒绝策略调用方提供的 fallback（如回 503/ERROR 帧），不丢无声</li>
 *   <li>可配执行超时（默认 30s）：超时直接回错误响应并放弃该次结果——
 *       死循环脚本不再阻塞线程（**共享超时调度器**定时中断工作线程；**不**为每次执行新起线程）</li>
 * </ul>
 *
 * <p>响应回写在业务线程发生——各协议 Handler 的写回操作需线程安全
 * （Netty Channel writeAndFlush 本身线程安全，可跨线程调用）。
 */
public final class ScriptExecutor {

    private static final Logger log = LoggerFactory.getLogger(ScriptExecutor.class);

    /** 执行结果回调：脚本正常完成。响应已写入 response。 */
    @FunctionalInterface
    public interface OnComplete {
        void done(ResponseContext response);
    }

    /** 执行失败回调（异常/超时/拒绝）。 */
    @FunctionalInterface
    public interface OnError {
        void fail(String reason);
    }

    private final ExecutorService pool;
    /**
     * 超时调度器（单 daemon 线程）：为每次执行排一个超时任务，代替**每请求一个看门狗线程**。
     * 后者会让常驻线程数 = TPS × 超时秒数（如 30s），几百 TPS 即数十万线程 → 必崩。
     */
    private final ScheduledExecutorService timeoutScheduler;
    /** 脚本超时（毫秒）；**可运行期热改**（{@link #applyLimits}），故非 final。 */
    private volatile long timeoutMillis;

    public ScriptExecutor(int coreThreads, int queueCapacity, long timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
        // 有界队列：溢出触发 RejectedExecutionException → 调用方 fallback
        this.pool = new ThreadPoolExecutor(
            coreThreads, coreThreads, 60L, TimeUnit.SECONDS,
            queueCapacity > 0 ? new LinkedBlockingQueue<>(queueCapacity) : new SynchronousQueue<>(),
            new DefaultThreadFactory("stub-script"),
            new ThreadPoolExecutor.AbortPolicy());
        this.timeoutScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "stub-script-timeout");
            t.setDaemon(true);
            return t;
        });
        log.info("脚本执行器就绪: 核心线程 {} / 队列 {} / 超时 {}ms", coreThreads, queueCapacity, timeoutMillis);
    }

    /** 默认构造：核心线程 CPU 核数（挡板交易多为 I/O 等待，线程数取满核），
     * 队列 1000，超时 30s。 */
    public ScriptExecutor() {
        this(Runtime.getRuntime().availableProcessors(), 1000, 30_000);
    }

    /**
     * **运行期热调整**池参数（《平台公共/06-运行期线程池调整》§2.1）：线程数与超时值。
     *
     * <ul>
     *   <li>**线程数**：`setCorePoolSize/setMaximumPoolSize`——增长即时；**缩小只收紧新的**，
     *       在途任务照跑完（Groovy 无法安全强杀）。**下限 1**（缩到 0 会冻结脚本执行），越界按 1 处理并告警。</li>
     *   <li>**超时值**：改为每次提交时读取（volatile），即改即生效。</li>
     *   <li>**队列容量**：**不支持运行期更换**（需重启）——换队列要转移在途任务，重且易错（见《06》§5-1）。</li>
     * </ul>
     */
    public synchronized void applyLimits(int threads, long timeoutMs) {
        int n = threads < 1 ? 1 : threads;
        if (threads < 1) {
            log.warn("scriptThreads={} 非法（下限 1，0 会冻结脚本执行），按 1 处理", threads);
        }
        if (pool instanceof ThreadPoolExecutor tpe) {
            int cur = tpe.getCorePoolSize();
            if (n != cur) {
                if (n > cur) {
                    tpe.setMaximumPoolSize(n);   // 先放宽 max 再抬 core：恒保持 core ≤ max
                    tpe.setCorePoolSize(n);
                } else {
                    tpe.setCorePoolSize(n);      // 先降 core 再收 max
                    tpe.setMaximumPoolSize(n);
                }
                log.info("脚本池线程数 {} → {}（队列容量不变；缩小只在途收紧新的）", cur, n);
            }
        }
        if (timeoutMs > 0 && timeoutMs != timeoutMillis) {
            log.info("脚本执行超时 {}ms → {}ms", timeoutMillis, timeoutMs);
            timeoutMillis = timeoutMs;
        }
    }

    /** 当前池线程数（供热调整日志 / 指标）。 */
    public int currentThreads() {
        return pool instanceof ThreadPoolExecutor tpe ? tpe.getCorePoolSize() : -1;
    }

    /**
     * 池状态快照（供 `/metrics` 出 `hermitix_script_pool_*` 三件套，《06》§4）。
     *
     * <p>一次拉齐三个数，避免 {@code /metrics} 渲染时**分三次读**而读到不一致的中间态
     * （比如刚从 8 抬到 24、队列还没动的瞬间）。
     *
     * @return {@code [线程数, 队列中等待任务数, 正在执行的脚本数]}
     */
    public int[] poolSnapshot() {
        if (!(pool instanceof ThreadPoolExecutor tpe)) {
            return new int[] { -1, 0, 0 };
        }
        return new int[] {
            tpe.getCorePoolSize(),
            tpe.getQueue().size(),     // SynchronousQueue（容量 0 配法）恒 0：本就没有排队位
            tpe.getActiveCount(),      // 正在跑任务的工作线程数
        };
    }

    /**
     * 提交一个**不跑脚本**的业务任务（复用同一线程池与队列限额）。
     *
     * <p>给「需要阻塞等待外部 IO」的协议用（典型：代理挡板等上游响应）。
     * 关键约束：调用方必须在**业务线程**执行体里阻塞，**不得**在 Netty 事件线程等
     * ——事件线程 await Netty Promise 会抛 {@code BlockingOperationException}。
     *
     * @throws java.util.concurrent.RejectedExecutionException 队列满（调用方须回过载响应）
     */
    public void submitRaw(Runnable task, String description) {
        final long submittedAtNanos = System.nanoTime();
        pool.submit(() -> {
            long waitedMs = (System.nanoTime() - submittedAtNanos) / 1_000_000;
            if (timeoutMillis > 0 && waitedMs > timeoutMillis) {
                log.warn("业务任务排队超时（{}ms > {}ms），丢弃: {}", waitedMs, timeoutMillis, description);
                return;
            }
            try {
                task.run();
            } catch (Throwable t) {
                // 业务任务内部本应各自兜底；这里再兜一层，避免异常把 worker 线程的栈吞掉
                log.error("业务任务异常: {}", description, t);
            }
        });
    }

    /**
     * 异步执行交易脚本。
     *
     * <p>事件线程调用；脚本提交到业务池，完成/失败经回调通知
     * （回调在业务线程执行——写回用 Netty 线程安全的 writeAndFlush）。
     * 队列满抛 RejectedExecutionException，由调用方捕获并立即回过载错误。
     *
     * @param transaction 目标交易
     * @param request     请求上下文（提交后只读，不跨请求共享）
     * @param response    响应上下文（脚本写入，回调回写）
     * @param description 用于日志的路由描述
     * @param onComplete  正常完成回调
     * @param onError     失败回调
     * @throws java.util.concurrent.RejectedExecutionException 队列满（调用方须回过载响应）
     */
    public void submit(Transaction transaction, RequestContext request, ResponseContext response,
                       String description, OnComplete onComplete, OnError onError) {
        final long submittedAtNanos = System.nanoTime();
        // 队列满 → pool.submit 抛 RejectedExecutionException，直接冒泡给调用方回过载响应（不吞）
        pool.submit(() -> {
            long waitedMs = (System.nanoTime() - submittedAtNanos) / 1_000_000;
            if (timeoutMillis > 0 && waitedMs > timeoutMillis) {
                // 排队已超时：直接放弃（脚本不再执行）
                onError.fail("排队超时（" + waitedMs + "ms > " + timeoutMillis + "ms）: " + description);
                return;
            }
            // 一次性收尾标记：谁先置位谁负责回调，杜绝「超时已回错、脚本又回成功」的双回
            AtomicBoolean finished = new AtomicBoolean(false);
            final Thread worker = Thread.currentThread();
            // 组级在途闸（《06》§2.2）：配额内立即过、超限则**在这里排队等**
            // （业务线程内阻塞，不碰 Netty 事件线程）。不丢、不 503——这是作者声明的配额，
            // 不是过载。必须在**进池之后**：否则会在事件线程上阻塞。
            // group 理论上必非空（生产路径都由注册器构造）；判空只为不让一个坏上游
            // 把整个请求打成 NPE——无组就不限，与"没写这个键"同路。
            Group gate = transaction.groupOrNull();
            boolean held = gate != null && gate.acquire();
            try {
                // 脚本执行超时：共享调度器排一个任务（不新起线程）。
                // ⚠ **必须在拿到闸之后才排**：早先它在 acquire 之前排，于是排队等待也被
                // 算进 `scriptTimeoutMs`——实测配了 `scriptMaxInflight` 的组，第 3 个并发
                // 请求会因「排队 2.4s + 脚本 1.2s > 超时 3s」而 500，比不加闸更糟。
                // 排队该由上面的「排队超时」管，脚本执行超时只该量脚本自己（见《06》§5-4b）。
                ScheduledFuture<?> timeoutTask = null;
                if (timeoutMillis > 0) {
                    timeoutTask = timeoutScheduler.schedule(() -> {
                        if (finished.compareAndSet(false, true)) {
                            // 超时：中断脚本；Groovy 无法强杀，纯自旋脚本仍会占住本线程，
                            // 但客户端**不再无限等待**——按超时回错误响应（类注释承诺的行为）。
                            worker.interrupt();
                            onError.fail("脚本执行超时（>" + timeoutMillis + "ms），已放弃本次结果: " + description);
                        }
                    }, timeoutMillis, TimeUnit.MILLISECONDS);
                }
                transaction.execute(request, response);
                if (timeoutTask != null) {
                    timeoutTask.cancel(false);   // 未到点则取消；已到点则由上面的 CAS 短路
                }
                if (finished.compareAndSet(false, true)) {
                    onComplete.done(response);
                }
            } catch (Exception e) {
                log.error("脚本执行异常: {}（{}ms）", description,
                    (System.nanoTime() - submittedAtNanos) / 1_000_000, e);
                if (finished.compareAndSet(false, true)) {
                    onError.fail("脚本执行异常: " + e.getMessage());
                }
            } finally {
                finished.set(true);
                if (gate != null) {
                    gate.release(held);
                }
            }
        });
    }

    /** 关闭（Starter shutdown 时调用；等待在途脚本最多 timeout 上限）。 */
    public void shutdown() {
        pool.shutdown();
        try {
            if (!pool.awaitTermination(timeoutMillis > 0 ? timeoutMillis : 10_000, TimeUnit.MILLISECONDS)) {
                log.warn("脚本执行器关闭超时，强制中断在途任务");
                pool.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pool.shutdownNow();
        }
        timeoutScheduler.shutdownNow();
    }
}
