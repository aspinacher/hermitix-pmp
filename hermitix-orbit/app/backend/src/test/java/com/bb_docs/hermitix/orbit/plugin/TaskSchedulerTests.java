package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ScheduledTaskHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 定时任务调度器 {@link TaskScheduler}：**cron 到点判定**与**水位持久化**（`sys_scheduled_run`）。
 *
 * <p>用真 SQLite + 真内核 SQL 目录钉三条语义：</p>
 * <ol>
 *   <li>**cron 非法 / 为空**的任务被跳过（记警告），不拖垮整轮 tick；</li>
 *   <li>**到点才跑**、跑完**推进水位**——下一次 tick 同一个任务不再重复触发；</li>
 *   <li>水位**读失败 / 写失败**只记警告、**不外溢**（一个坏任务不能拖垮调度线程）。</li>
 * </ol>
 *
 * <p>任务处理器用**测试内嵌的实现**（{@link CountingHandler}）——它只做「被调了几次」的计数，
 * 不依赖任何真实插件。清单的 {@code handler} 写它的**全限定类名**，
 * {@link PluginLoader} 按 FQCN 反射实例化（同生产路径）。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
class TaskSchedulerTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        // 内核 SQL 目录是全局的：已有（其它测试装载过）则直接用，避免重复 key
        if (!SqlCatalog.keys().contains("kernel.scheduledRun.get")) {
            try (InputStream in = TaskSchedulerTests.class.getResourceAsStream("/db/sql/kernel.sql")) {
                SqlCatalog.loadText("kernel", new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        Path root = TestTemp.dir("task-scheduler-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("scheduler.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clearWatermark() {
        // **重建**而非只清空：有两个用例会 `drop table`（钉「水位表读不到 / 写不到」），
        // 而 SQLite 的 drop 不可回滚——不重建的话，后面的用例会接着撞「表不存在」。
        db.execute("create table if not exists sys_scheduled_run (task_key text primary key, last_fire text)");
        db.execute("create table if not exists sys_scheduler_lease "
                + "(name text primary key, owner text, expire_time text)");
        db.execute("delete from sys_scheduled_run");
        db.execute("delete from sys_scheduler_lease");
        db.execute("delete from sys_config");
        CountingHandler.calls.set(0);
        FailingHandler.calls.set(0);
    }

    // ── cron 到点判定 ───────────────────────────────────────────────────

    /**
     * **cron 为空 / 空白**的任务不算到点 → 跳过。
     *
     * <p>为什么单独钉：cron 是清单里写的，插件作者可能留空或只写空格——
     * 那不是「每分钟跑一次」，而是「这个任务没配」。</p>
     */
    @Test
    void blankCronTaskIsNeverDue() {
        // cron 为 null：清单原样保留，判定时直接跳过
        TaskScheduler blank = schedulerWithHandler(CountingHandler.class, null);
        assertEquals(0, blank.tick(due()), "cron 为 null → 不跑");
        assertEquals(0, CountingHandler.calls.get(), "处理器一次都没被回调");

        TaskScheduler empty = schedulerWithHandler(CountingHandler.class, "");
        assertEquals(0, empty.tick(due()), "cron 为空串 → 不跑");

        TaskScheduler spaces = schedulerWithHandler(CountingHandler.class, "   ");
        assertEquals(0, spaces.tick(due()), "cron 为空白 → 不跑");
        assertEquals(0, CountingHandler.calls.get(), "处理器一次都没被回调");
    }

    /** **cron 非法**（解析抛异常）→ 跳过这条任务、记警告，**不拖垮整轮 tick**。 */
    @Test
    void illegalCronIsSkippedWithoutFailingTheTick() {
        TaskScheduler scheduler = schedulerWithHandler(CountingHandler.class, "这不是 cron");

        assertEquals(0, scheduler.tick(due()), "非法 cron → 不跑");
        assertEquals(0, CountingHandler.calls.get(), "处理器没被回调");
    }

    /** **到点才跑**：cron 已到点 → 回调处理器一次。 */
    @Test
    void dueTaskIsInvokedOnce() {
        TaskScheduler scheduler = scheduler("* * * * * ?");

        // 每秒一次的 cron（Quartz 表达式支持秒位）；水位取**启动时刻** → 现在已过它 → 到点
        assertEquals(1, scheduler.tick(due()), "到点的任务跑了一次");
        assertEquals(1, CountingHandler.calls.get(), "处理器被回调一次");
    }

    /** **没到点** → 不跑（cron 一年才一次，水位是启动时刻）。 */
    @Test
    void taskNotYetDueIsNotInvoked() {
        TaskScheduler scheduler = scheduler("0 0 1 1 ? 2099");

        assertEquals(0, scheduler.tick(due()), "没到点 → 不跑");
        assertEquals(0, CountingHandler.calls.get(), "处理器没被回调");
    }

    // ── 水位持久化 ─────────────────────────────────────────────────────

    /**
     * 跑完**推进水位**：同一任务下一次 tick 不再重复触发。
     *
     * <p>这是「重启不重复触发」的根据——水位落在 {@code sys_scheduled_run}。</p>
     */
    @Test
    void watermarkAdvancesSoTheTaskDoesNotRunTwice() {
        TaskScheduler scheduler = scheduler("* * * * * ?");
        Instant now = due();

        assertEquals(1, scheduler.tick(now), "第一次跑");
        assertEquals(0, scheduler.tick(now), "第二次不重复跑");
        assertEquals(1, CountingHandler.calls.get(), "处理器只被回调一次");
    }

    /** 水位**有行但值为空** → 按**启动时刻**算水位，不会把任务永远钉死。 */
    @Test
    void emptyWatermarkFallsBackToBootTime() {
        TaskScheduler scheduler = scheduler("* * * * * ?");

        // 水位行存在但 last_fire 为 null → 回落启动时刻
        db.insert("insert into sys_scheduled_run (task_key, last_fire) values ('demo:demo.tick', null)",
                List.of());
        // 回落启动时刻 → 「每秒一次」的 cron 现在已到点 → 照跑
        assertEquals(1, scheduler.tick(due()), "水位为空 → 回落启动时刻，任务照跑");
        assertEquals(1, CountingHandler.calls.get(), "处理器被回调一次");
    }

    /** 水位**读失败**（表不存在）→ 记警告、按启动时刻算，**不外溢**。 */
    @Test
    void watermarkReadFailureDoesNotBreakTheTick() {
        TaskScheduler scheduler = scheduler("* * * * * ?");

        db.execute("drop table if exists sys_scheduled_run");

        int ran = scheduler.tick(due());
        // 水位读不到 → 回落启动时刻 → 「每秒一次」的 cron 仍算到点 → 跑
        assertEquals(1, ran, "水位读失败只记警告，任务照跑");
        assertEquals(1, CountingHandler.calls.get(), "处理器被回调一次");
    }

    /** 水位**写失败**（表不存在）→ 记警告、**不外溢**，任务本身算跑过了。 */
    @Test
    void watermarkWriteFailureDoesNotBreakTheTick() {
        TaskScheduler scheduler = scheduler("* * * * * ?");

        db.execute("drop table if exists sys_scheduled_run");

        int ran = scheduler.tick(due());
        assertEquals(1, ran, "水位写失败只记警告，任务照跑");
        assertEquals(1, CountingHandler.calls.get(), "处理器被回调一次");
    }

    // ── 摘要 ───────────────────────────────────────────────────────────

    /** 摘要列出**插件 / key / cron**（运维与测试要看「平台上有哪些定时任务」）。 */
    @Test
    void taskSummaryListsPluginKeyAndCron() {
        TaskScheduler scheduler = scheduler("* * * * * ?");

        List<Map<String, Object>> summary = scheduler.tasks();
        assertEquals(1, summary.size(), "一个插件一个任务");
        assertEquals("demo", summary.get(0).get("plugin"), "摘要带插件 id");
        assertEquals("demo.tick", summary.get(0).get("key"), "摘要带任务 key");
        assertEquals("* * * * * ?", summary.get(0).get("cron"), "摘要带 cron");
    }

    /** **强制跑**（运维 / 测试用）：忽略 cron、也**不动水位**。 */
    @Test
    void runAllIgnoresCronAndDoesNotAdvanceWatermark() {
        TaskScheduler scheduler = scheduler("0 0 1 1 ? 2099");   // 永不触发

        assertEquals(1, scheduler.runAll(), "强制跑无视 cron");
        assertEquals(1, CountingHandler.calls.get(), "处理器被回调一次");
        // 水位没动 → 下次 tick 仍按「没触发过」算
        assertEquals(0, db.count("select count(1) from sys_scheduled_run"), "强制跑不动水位");
    }

    /** 任务抛异常 → 只记警告、算失败，**不外溢**（一个坏任务不能拖垮调度线程）。 */
    @Test
    void failingTaskDoesNotBreakTheTick() {
        // 清单里 handler 指向一个「抛异常」的测试类
        TaskScheduler failing = schedulerWithHandler(FailingHandler.class, "* * * * * ?");

        int ran = failing.tick(due());
        assertEquals(0, ran, "任务抛异常 → 算失败（返回 0），不外溢");
        assertEquals(1, FailingHandler.calls.get(), "处理器确实被调过");
        assertEquals(0, CountingHandler.calls.get(), "正常处理器没被牵连");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    /** 只计数的任务处理器（不依赖任何真实插件）。 */
    public static class CountingHandler implements ScheduledTaskHandler {
        static final AtomicInteger calls = new AtomicInteger();

        @Override
        public void handle(ScriptContext ctx) {
            calls.incrementAndGet();
        }
    }

    /** 只会抛异常的任务处理器——钉「任务炸了不拖垮调度线程」。 */
    public static class FailingHandler implements ScheduledTaskHandler {
        static final AtomicInteger calls = new AtomicInteger();

        @Override
        public void handle(ScriptContext ctx) {
            calls.incrementAndGet();
            throw new IllegalStateException("任务内部炸了");
        }
    }

    /** 建一个调度器：注册一个「demo」插件，声明一个定时任务，处理器用给定的类。 */
    private static TaskScheduler schedulerWithHandler(Class<?> handlerClass, String cron) {
        PluginRegistry registry = registry();
        PluginLoader.LoadedPlugin plugin = new PluginLoader.LoadedPlugin();
        PluginManifest manifest = new PluginManifest();
        manifest.id = "demo";
        // 用 LinkedHashMap 而非 Map.of —— Map.of 不接受 null 值（cron 允许为 null）
        Map<String, Object> task = new java.util.LinkedHashMap<>();
        task.put("key", "demo.tick");
        task.put("cron", cron);
        task.put("handler", handlerClass.getName());
        manifest.scheduledTasks = List.of(task);
        plugin.manifest = manifest;
        registry.register(plugin);

        return new TaskScheduler(registry, new PluginLoader(new ObjectMapper()), db, (event, payload) -> { });
    }

    /**
     * 一个**已到点**的时刻：调度器的「上次触发」水位默认是**启动时刻**，
     * 故要判「到点」得给一个**晚于启动时刻**的 {@code now}。
     */
    private static Instant due() {
        return Instant.now().plusSeconds(1);
    }

    /** 用计数处理器建调度器。 */
    private static TaskScheduler scheduler(String cron) {
        return schedulerWithHandler(CountingHandler.class, cron);
    }

    private static PluginRegistry registry() {
        return new PluginRegistry(new SystemConfigStore(database), new MenuConfigStore(database), true);
    }
}
