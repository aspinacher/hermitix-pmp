package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.EventPublisher;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ScheduledTaskHandler;
import org.quartz.CronExpression;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.ParseException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * **定时任务调度器**（内核）：把各插件清单声明的 `scheduledTasks` 按 **Quartz cron 表达式**到点回调。
 *
 * <p>只用 Quartz 的 **{@link CronExpression}**（纯解析 / 计算，无线程、无 JobStore）——真正的心跳是一个
 * **守护线程**的 {@link ScheduledExecutorService}，每 {@value #TICK_SECONDS} 秒 tick 一次：对每个任务算
 * 「**上次触发**之后的下一个到点时刻」，若已到点则回调其 {@link ScheduledTaskHandler}。这样**不引 Quartz 的
 * 线程池 / 持久化**（单机心跳），进程退出也不会被挂住。</p>
 *
 * <p><b>水位持久化</b>：每个任务的「上次触发」记在 `sys_scheduled_run`——重启后**不丢**（漏掉的那次会在下次
 * tick 补上）、也**不重复**触发（内存水位会随重启清零，那正是重复触发的根因）。</p>
 *
 * <p>任务由**系统**触发：{@link ScriptContext} 只有 `db` 与事件发布器，无请求 / 无用户。**任务抛出只记警告**。</p>
 */
public class TaskScheduler {

    private static final Logger log = LoggerFactory.getLogger(TaskScheduler.class);
    /** 心跳间隔（秒）——cron 最小粒度是分钟，30 秒足够、开销可忽略。 */
    private static final long TICK_SECONDS = 30;
    /** 调度租约名（单例行）与租期：租期 > 心跳，实例挂掉后别的实例可接管。 */
    private static final String LEASE_NAME = "scheduler";
    private static final long LEASE_MILLIS = 90_000;

    private final PluginRegistry registry;
    private final PluginLoader loader;
    private final DataAccess db;
    private final EventPublisher events;
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "hermitix-orbit-scheduler");
        thread.setDaemon(true);
        return thread;
    });
    /** 进程启动时刻：某任务**从未触发过**时，以它为「上次触发」水位——于是它会在**启动后的下一个到点**才跑。 */
    private final Instant bootAt = Instant.now();
    /** 本实例标识（租约用）：多实例部署时区分「谁持有租约」。 */
    private final String owner = UUID.randomUUID().toString();

    public TaskScheduler(PluginRegistry registry, PluginLoader loader, DataAccess db, EventPublisher events) {
        this.registry = registry;
        this.loader = loader;
        this.db = db;
        this.events = events;
    }

    /** 启动心跳（守护线程，进程退出即止）。 */
    public void start() {
        executor.scheduleWithFixedDelay(this::heartbeat, TICK_SECONDS, TICK_SECONDS, TimeUnit.SECONDS);
        log.info("定时任务调度器已启动（每 {} 秒 tick 一次）", TICK_SECONDS);
    }

    /** 停止心跳（进程退出 / 测试收尾）。 */
    public void stop() {
        executor.shutdownNow();
    }

    private void heartbeat() {
        Instant now = Instant.now();
        try {
            // 多实例部署：**抢到租约的实例才是「主」**、才跑任务；其余实例空转（避免重复触发）
            if (!acquireLease(db, owner, now)) {
                return;
            }
            tick(now);
        } catch (RuntimeException error) {
            log.warn("定时任务心跳异常：{}", error.getMessage());
        }
    }

    /**
     * 抢 / 续**调度租约**：成功（本实例持有）返回 true。行不存在则插入（首次）；租约过期可被别的实例**接管**。
     *
     * <p>一段「条件 UPDATE」即可原子完成「续租 / 接管过期」：`where name=? and (owner=? or expire_time<?)`。</p>
     */
    static boolean acquireLease(DataAccess db, String owner, Instant now) {
        String nowText = String.valueOf(now.toEpochMilli());
        String expireText = String.valueOf(now.toEpochMilli() + LEASE_MILLIS);
        try {
            int renewed = db.execute(SqlCatalog.sql("kernel.schedulerLease.acquire"),
                    List.of(owner, expireText, LEASE_NAME, owner, nowText));
            if (renewed > 0) {
                return true;   // 新租 / 续租 / 接管过期租约
            }
        } catch (RuntimeException error) {
            log.warn("调度租约更新失败：{}", error.getMessage());
            return false;
        }
        try {
            db.insert(SqlCatalog.sql("kernel.schedulerLease.insert"), List.of(LEASE_NAME, owner, expireText));
            return true;   // 首次：行还不存在，插进去即持有
        } catch (RuntimeException conflict) {
            return false;  // 已被别的实例持有且未过期
        }
    }

    /** tick 一次：跑每个「上次触发之后已到点」的任务，返回本轮执行数。 */
    public int tick(Instant now) {
        int ran = 0;
        for (Map<String, Object> item : registry.scheduledTasks()) {
            if (runIfDue(item, now)) {
                ran++;
            }
        }
        return ran;
    }

    /** **强制**跑一遍所有任务（忽略 cron，也**不动水位**）——运维 / 测试用；返回执行数。 */
    public int runAll() {
        int ran = 0;
        for (Map<String, Object> item : registry.scheduledTasks()) {
            if (invoke(item)) {
                ran++;
            }
        }
        return ran;
    }

    /** 当前声明的定时任务摘要：`[{plugin, key, cron}]`（运维 / 测试查看）。 */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> tasks() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> item : registry.scheduledTasks()) {
            PluginLoader.LoadedPlugin plugin = (PluginLoader.LoadedPlugin) item.get("plugin");
            Map<String, Object> task = (Map<String, Object>) item.get("task");
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("plugin", plugin.manifest.id);
            summary.put("key", task.get("key"));
            summary.put("cron", task.get("cron"));
            result.add(summary);
        }
        return result;
    }

    /** 该任务在「上次触发」之后是否已到点；到点则执行并**推进水位**。 */
    @SuppressWarnings("unchecked")
    private boolean runIfDue(Map<String, Object> item, Instant now) {
        PluginLoader.LoadedPlugin plugin = (PluginLoader.LoadedPlugin) item.get("plugin");
        Map<String, Object> task = (Map<String, Object>) item.get("task");
        String cron = task.get("cron") == null ? null : task.get("cron").toString();
        if (cron == null || cron.trim().isEmpty()) {
            return false;
        }
        String taskKey = plugin.manifest.id + ":" + task.get("key");
        Instant since = lastFire(taskKey);
        try {
            Date next = new CronExpression(cron).getNextValidTimeAfter(Date.from(since));
            if (next == null || next.toInstant().isAfter(now)) {
                return false;
            }
        } catch (ParseException error) {
            log.warn("定时任务 cron 非法（跳过）：key={} cron={}", taskKey, cron);
            return false;
        }
        boolean ran = invoke(item);
        persistLastFire(taskKey, now);
        return ran;
    }

    /** 上次触发时刻（`sys_scheduled_run` 水位；无则用启动时刻）。 */
    private Instant lastFire(String taskKey) {
        try {
            Map<String, Object> row = db.one(SqlCatalog.sql("kernel.scheduledRun.get"), List.of(taskKey));
            if (row != null && row.get("last_fire") != null) {
                return Instant.ofEpochMilli(Long.parseLong(row.get("last_fire").toString()));
            }
        } catch (RuntimeException error) {
            log.warn("读取定时任务水位失败（按启动时刻算）：key={} 原因={}", taskKey, error.getMessage());
        }
        return bootAt;
    }

    /** 推进水位（epoch 毫秒文本），持久化失败只记警告。 */
    private void persistLastFire(String taskKey, Instant at) {
        String value = String.valueOf(at.toEpochMilli());
        try {
            if (db.one(SqlCatalog.sql("kernel.scheduledRun.get"), List.of(taskKey)) == null) {
                db.insert(SqlCatalog.sql("kernel.scheduledRun.insert"), List.of(taskKey, value));
            } else {
                db.execute(SqlCatalog.sql("kernel.scheduledRun.update"), List.of(value, taskKey));
            }
        } catch (RuntimeException error) {
            log.warn("定时任务水位持久化失败：key={} 原因={}", taskKey, error.getMessage());
        }
    }

    /** 实例化并回调一个任务处理器；失败只记警告。 */
    @SuppressWarnings("unchecked")
    private boolean invoke(Map<String, Object> item) {
        PluginLoader.LoadedPlugin plugin = (PluginLoader.LoadedPlugin) item.get("plugin");
        Map<String, Object> task = (Map<String, Object>) item.get("task");
        Object key = task.get("key");
        try {
            ScheduledTaskHandler handler = loader.scheduledTaskHandlerFor(plugin, task);
            ScriptContext ctx = new ScriptContext(db);
            ctx.events = events;
            handler.handle(ctx);
            return true;
        } catch (RuntimeException error) {
            log.warn("定时任务执行失败（跳过）：plugin={} key={} 原因={}", plugin.manifest.id, key, error.getMessage());
            return false;
        }
    }
}
