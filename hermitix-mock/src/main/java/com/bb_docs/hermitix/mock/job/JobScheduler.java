package com.bb_docs.hermitix.mock.server.job;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.engine.job.JobGroovyScriptEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 定时任务调度器：按 schedule 定义（cron / fixedRate / fixedDelay）周期执行交易脚本。
 *
 * <p>重建策略：扫描后对比"任务签名集合"（任务名 + 调度定义 + 脚本 mtime），
 * 变化才停旧建新——避免每轮热扫描打断 fixedRate 节奏。
 */
public class JobScheduler {

    private static final Logger log = LoggerFactory.getLogger(JobScheduler.class);

    /** 单个任务的调度句柄。 */
    private static class JobHandle {
        final String signature;
        /** 下一次触发的句柄；cron 链每次重排会**原地更新**（保留 fireCount/running）。未调度（停用/无效）为 null。 */
        volatile ScheduledFuture<?> future;
        final AtomicInteger fireCount = new AtomicInteger();
        /** 上一次执行是否仍在跑（防重叠 + 防被「死循环任务」反复堆叠；见 J-4）。 */
        final AtomicBoolean running = new AtomicBoolean(false);
        /** 本「仍在跑」episode 是否已告警过（免得每次触发都刷屏）。 */
        final AtomicBoolean warnedOverlap = new AtomicBoolean(false);
        final JobGroovyScriptEngine.JobTransaction transaction;

        JobHandle(String signature, JobGroovyScriptEngine.JobTransaction transaction) {
            this.signature = signature;
            this.transaction = transaction;
        }
    }

    private final JobGroovyScriptEngine engine;
    /** 监控指标（进程级）：每次任务执行按 (组, 任务) 记一次。 */
    private final Metrics metrics;
    /** 触发池（调度线程）：到点把任务**提交**到执行池，不在此跑脚本（J-4）。 */
    private final ScheduledExecutorService executor;
    /** 组名/任务名 -> 调度句柄。 */
    private final Map<String, JobHandle> jobs = new ConcurrentHashMap<>();

    /** **执行池**：任务脚本从这里跑，**不占调度线程**（`job-fire`）——否则一个死循环脚本会卡住
     *  它自己的 `scheduleAtFixedRate`（J-4）。Groovy 无法被强制中断，故不做「超时强杀」：
     *  只保证**调度不被拖住**，并靠 {@code running} 标记**跳过重叠触发**（下一次触发时上一次若未结束）。 */
    private final ExecutorService workerPool;

    /** 交易对象 -> 稳定签名字符串（首次见到时分配自增序号）。
     *  用 IdentityHashMap（引用判等）而非 {@code identityHashCode}：后者会碰撞
     *  （碰撞 ⇒ 交易已重建却判"未变化" ⇒ 脚本更新后仍跑旧逻辑）。
     *  访问点（identityKey / schedule）都发生在 {@code synchronized} 方法内，无需再包同步 map。 */
    private final Map<JobGroovyScriptEngine.JobTransaction, String> identityKeys = new java.util.IdentityHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong identitySeq = new java.util.concurrent.atomic.AtomicLong();

    /** 交易的稳定签名：同一对象恒等，不同对象必不等。调用方须持本对象锁。 */
    private String identityKey(JobGroovyScriptEngine.JobTransaction tx) {
        return identityKeys.computeIfAbsent(tx, k -> "tx#" + identitySeq.incrementAndGet());
    }

    /** 默认任务线程数：{@code max(2, CPU/2)}（与其他协议一致的口径）。 */
    public static int defaultThreads() {
        return Math.max(2, Runtime.getRuntime().availableProcessors() / 2);
    }

    /** 默认：触发/执行线程各 {@link #defaultThreads()} 个。 */
    public JobScheduler(JobGroovyScriptEngine engine, Metrics metrics) {
        this(engine, metrics, defaultThreads());
    }

    /** 指定触发/执行线程数（J-3：配置 {@code hermitix.jobServer.threads}）。 */
    public JobScheduler(JobGroovyScriptEngine engine, Metrics metrics, int threads) {
        this.engine = engine;
        this.metrics = metrics;
        int n = Math.max(1, threads);
        this.executor = Executors.newScheduledThreadPool(n, r -> {
            Thread t = new Thread(r, "job-fire");
            t.setDaemon(true);
            return t;
        });
        this.workerPool = Executors.newFixedThreadPool(n, r -> {
            Thread t = new Thread(r, "job-exec");
            t.setDaemon(true);
            return t;
        });
        log.info("定时任务调度器就绪: 触发/执行线程各 {} 个", n);
    }

    /**
     * 引擎扫描后的重建入口：对比签名集合，变化的任务重启调度。
     *
     * @return 本次调度快照（日志/观测用）
     */
    public synchronized List<Map<String, Object>> rebuildIfChanged() {
        // 计算当前任务签名
        Map<String, String> signatures = new LinkedHashMap<>();
        Map<String, JobGroovyScriptEngine.JobTransaction> current = new LinkedHashMap<>();
        for (var group : engine.allGroups()) {
            for (Transaction tx : group.transactions.values()) {
                if (!(tx instanceof JobGroovyScriptEngine.JobTransaction jt)) {
                    continue;
                }
                String key = group.name + "/" + jt.getName();
                current.put(key, jt);
                // 签名 = 交易对象**引用**的稳定标识：同一对象恒等、不同对象必不等。
                // （不能用 identityHashCode——哈希会碰撞，两个不同对象可能同值，
                //  导致交易已重建却判为"未变化"，脚本更新后仍继续跑旧逻辑。）
                signatures.put(key, identityKey(jt));
            }
        }

        // **回收身份键**：交易被改动/删除后引擎会重建 Transaction 对象并弃用旧对象，
        // 若不从 identityKeys 移除，每改一次脚本就残留一条引用（键 + 旧交易对象都留得住）。
        // 只保留 current（当前存活交易），其余一律清——签名只在本次循环内用得到。
        identityKeys.keySet().retainAll(current.values());

        // 签名一致的保留；变化/新增的（重）调度；消失的取消
        boolean changed = false;
        List<String> toRemove = new ArrayList<>();
        for (var e : jobs.entrySet()) {
            String sig = signatures.get(e.getKey());
            if (sig == null || !sig.equals(e.getValue().signature)) {
                if (e.getValue().future != null) {
                    e.getValue().future.cancel(false);   // 停用/无效任务 future 为 null，勿空指针
                }
                toRemove.add(e.getKey());
                changed = true;
            }
        }
        toRemove.forEach(jobs::remove);

        for (var e : current.entrySet()) {
            if (jobs.containsKey(e.getKey())) {
                continue; // 未变化
            }
            // 单个任务调度失败不应中断其余任务的调度（如 fixedRate<=0 会让 scheduleAtFixedRate 抛异常）
            try {
                schedule(e.getKey(), e.getValue());
            } catch (Exception ex) {
                log.error("调度任务失败，跳过: {}", e.getKey(), ex);
            }
            changed = true;
        }

        if (changed) {
            log.info("定时任务调度已重建（{} 个任务）: {}", jobs.size(), jobs.keySet());
        }
        return jobStates();
    }

    /** 调度单个任务（enabled=false 或定义无效则仅注册不调度）。 */
    private void schedule(String key, JobGroovyScriptEngine.JobTransaction tx) {
        // 句柄先建后调度（cron 链需要句柄以复用 fireCount/running，见 scheduleCron）。
        // 签名用稳定身份键（见 identityKey），避免 identityHashCode 碰撞导致漏重排。
        JobHandle handle = new JobHandle(identityKey(tx), tx);
        jobs.put(key, handle);

        var schedule = tx.getSchedule();
        if (!schedule.valid()) {
            log.warn("定时任务 {} 调度定义无效（须指定 cron/fixedRate/fixedDelay 之一），已注册但未调度", key);
            return;
        }
        if (!schedule.enabled()) {
            log.info("定时任务 {} 已停用（enabled: false）", key);
            return;
        }

        if (schedule.cron() != null) {
            CronExpression cron;
            try {
                cron = new CronExpression(schedule.cron());
            } catch (IllegalArgumentException e) {
                log.error("定时任务 {} cron 无效: {}", key, e.getMessage());
                return;
            }
            handle.future = scheduleCron(key, handle, cron);
        } else if (schedule.fixedRateSeconds() != null) {
            if (schedule.fixedRateSeconds() <= 0) {
                log.warn("定时任务 {} fixedRate 须为正数秒，已注册但未调度: {}", key, schedule.fixedRateSeconds());
                return;
            }
            handle.future = executor.scheduleAtFixedRate(() -> fire(key, handle),
                0, schedule.fixedRateSeconds(), TimeUnit.SECONDS);
        } else {
            long delay = schedule.fixedDelaySeconds();
            if (delay <= 0) {
                log.warn("定时任务 {} fixedDelay 须为正数秒，已注册但未调度: {}", key, schedule.fixedDelaySeconds());
                return;
            }
            // fixedDelay = 上次**结束**到下次开始：用一次性调度链（完成后才排下一次），
            // 而非 scheduleWithFixedDelay —— 后者按 fire() 返回（仅提交）起算，会退化成 fixedRate。
            handle.future = executor.schedule(() -> fireFixedDelay(key, handle, delay), 0, TimeUnit.SECONDS);
        }
        log.info("定时任务已调度: {}（{}）", key, schedule.describe());
    }

    /** fixedDelay：在 workerPool 执行脚本，**脚本结束后**再等 delay 秒排下一次。 */
    private void fireFixedDelay(String key, JobHandle handle, long delaySeconds) {
        if (jobs.get(key) != handle) {
            return;   // 句柄已被替换/移除（脚本变更、取消、shutdown）⇒ 别跑旧交易（与 cron 链一致）
        }
        if (!handle.running.compareAndSet(false, true)) {
            scheduleNextFixedDelay(key, handle, delaySeconds);   // 兜底（fixedDelay 天然不重叠）
            return;
        }
        int count = handle.fireCount.incrementAndGet();
        runJobOnce(key, handle, count, () -> scheduleNextFixedDelay(key, handle, delaySeconds));
    }

    /** 排 fixedDelay 的下一次（句柄已被替换/移除则终止链）。 */
    private void scheduleNextFixedDelay(String key, JobHandle handle, long delaySeconds) {
        if (jobs.get(key) != handle) {
            return;
        }
        handle.future = executor.schedule(() -> fireFixedDelay(key, handle, delaySeconds),
            delaySeconds, TimeUnit.SECONDS);
    }

    /** cron 链式调度：算下次触发 → 到点执行 → 再算下次。 */
    private ScheduledFuture<?> scheduleCron(String key, JobHandle handle, CronExpression cron) {
        long next = cron.nextFireTime(System.currentTimeMillis());
        if (next < 0) {
            log.warn("定时任务 {} cron 无法命中未来时间: {}", key, cron);
            return null;
        }
        long delay = Math.max(0, next - System.currentTimeMillis());
        return executor.schedule(() -> {
            // 句柄已被替换/移除（脚本变更、取消、shutdown）⇒ 本链终止，避免旧链复活
            if (jobs.get(key) != handle) {
                return;
            }
            fire(key, handle);
            if (jobs.get(key) == handle) {
                // **原地更新同一句柄**的 future —— 保留 fireCount/running，否则每次触发都被重置
                // （fireCount 恒为 1、「上一次未结束」判据失效，J-4 防重叠形同虚设）
                handle.future = scheduleCron(key, handle, cron);
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    /** 触发一次任务：提交到执行池，**不在调度线程上跑脚本**（J-4）。 */
    private void fire(String key, JobHandle handle) {
        // 上一次还没跑完就跳过本次（防重叠；死循环任务只占一个执行线程，不会把调度线程拖住）
        if (!handle.running.compareAndSet(false, true)) {
            if (handle.warnedOverlap.compareAndSet(false, true)) {
                log.warn("定时任务 {} 上一次执行尚未结束，跳过本次触发（若长期如此，多半是脚本卡住/死循环——J-4）", key);
            }
            return;
        }
        int count = handle.fireCount.incrementAndGet();
        runJobOnce(key, handle, count, null);
    }

    /** 在 workerPool 跑一次任务脚本；onFinished 在**收尾**（清 running/告警标记）后调用
     *  ——fixedDelay 用它排下一次，普通触发传 null。 */
    private void runJobOnce(String key, JobHandle handle, int count, Runnable onFinished) {
        final JobGroovyScriptEngine.JobTransaction tx = handle.transaction;
        try {
            workerPool.submit(() -> {
                long start = System.nanoTime();
                boolean failed = false;
                try {
                    JobRequestContext request = new JobRequestContext(tx.getName(),
                        tx.getSchedule().describe(), count, System.currentTimeMillis());
                    JobResponseContext response = new JobResponseContext();
                    tx.execute(request, response);
                    String body = response.getBody();
                    log.info("定时任务 {} 第 {} 次执行完成，结果: {}", key, count,
                        body == null || body.isBlank() ? "(无输出)" : body);
                } catch (Exception e) {
                    failed = true;
                    log.error("定时任务 {} 第 {} 次执行失败: {}", key, count, e.getMessage(), e);
                } finally {
                    metrics.recordJob(tx.getGroup(), tx.getName(),
                        (System.nanoTime() - start) / 1000, failed);
                    handle.running.set(false);
                    handle.warnedOverlap.set(false);
                    if (onFinished != null) {
                        onFinished.run();
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            // workerPool 已停（shutdown 竞态）：别让 running 卡死
            handle.running.set(false);
            log.warn("定时任务 {} 提交失败（执行池已关闭），跳过本次: {}", key, e.toString());
        }
    }

    /** 任务状态清单（观测用）。 */
    public List<Map<String, Object>> jobStates() {
        List<Map<String, Object>> result = new ArrayList<>();
        jobs.forEach((key, h) -> {
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("job", key);
            state.put("schedule", h.transaction.getSchedule().describe());
            state.put("scheduled", h.future != null && !h.future.isCancelled());
            state.put("fireCount", h.fireCount.get());
            result.add(state);
        });
        return result;
    }

    /** 停止全部调度（进程退出时）。 */
    public synchronized void shutdown() {
        executor.shutdownNow();
        workerPool.shutdownNow();
        jobs.clear();
        log.info("定时任务调度器已停止");
    }

}