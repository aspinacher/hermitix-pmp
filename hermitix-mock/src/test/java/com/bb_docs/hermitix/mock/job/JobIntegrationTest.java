package com.bb_docs.hermitix.mock.server.job;

import com.bb_docs.hermitix.mock.server.engine.job.JobGroovyScriptEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 定时任务调度集成测试：
 * TempDir 构造任务组 zip → 引擎扫描 → JobScheduler 调度 →
 * 真实等待断言执行次数 / enabled=false 不执行 / 签名重建。
 */
class JobIntegrationTest {

    @TempDir
    Path tempRoot;

    private Path scriptRootDir;
    private JobGroovyScriptEngine engine;
    private JobScheduler scheduler;

    @BeforeEach
    void setUp() throws IOException {
        scriptRootDir = tempRoot.resolve("scripts").resolve("jobServer");
        Files.createDirectories(scriptRootDir);
    }

    @AfterEach
    void tearDown() {
        if (scheduler != null) {
            scheduler.shutdown();
        }
        if (engine != null) {
            engine.close();
        }
    }

    /** 构造一个 fixedRate 任务（脚本向临时文件追加行计数）。 */
    private void writeCounterJob(String txName, String fixedRate, String enabled) throws IOException {
        Path txDir = scriptRootDir.resolve("demo").resolve(txName);
        Files.createDirectories(txDir);
        String marker = tempRoot.resolve(txName + ".count").toString().replace("\\", "/");
        Files.writeString(txDir.resolve("transaction.yaml"), """
            main: main.groovy
            entry: execute
            schedule:
              fixedRate: %s
              enabled: %s
            """.formatted(fixedRate, enabled));
        Files.writeString(txDir.resolve("main.groovy"), """
            import com.bb_docs.hermitix.mock.server.job.JobRequestContext
            import com.bb_docs.hermitix.mock.server.job.JobResponseContext

            void execute(JobRequestContext request, JobResponseContext response) {
                new File('%s') << request.getAttribute('fireCount') + '\\n'
                response.setPayloadText('tick-' + request.getAttribute('fireCount'))
            }
            """.formatted(marker));
    }

    /** 构造一个 cron 任务（脚本向临时文件追加行计数）。 */
    private void writeCronJob(String txName, String cron) throws IOException {
        Path txDir = scriptRootDir.resolve("demo").resolve(txName);
        Files.createDirectories(txDir);
        String marker = tempRoot.resolve(txName + ".count").toString().replace("\\", "/");
        Files.writeString(txDir.resolve("transaction.yaml"), """
            main: main.groovy
            entry: execute
            schedule:
              cron: "%s"
              enabled: true
            """.formatted(cron));
        Files.writeString(txDir.resolve("main.groovy"), """
            import com.bb_docs.hermitix.mock.server.job.JobRequestContext
            import com.bb_docs.hermitix.mock.server.job.JobResponseContext

            void execute(JobRequestContext request, JobResponseContext response) {
                new File('%s') << request.getAttribute('fireCount') + '\\n'
                response.setPayloadText('tick-' + request.getAttribute('fireCount'))
            }
            """.formatted(marker));
    }

    /** 构造一个 fixedDelay 任务（脚本向临时文件追加行计数）。 */
    private void writeDelayJob(String txName, String fixedDelay) throws IOException {
        Path txDir = scriptRootDir.resolve("demo").resolve(txName);
        Files.createDirectories(txDir);
        String marker = tempRoot.resolve(txName + ".count").toString().replace("\\", "/");
        Files.writeString(txDir.resolve("transaction.yaml"), """
            main: main.groovy
            entry: execute
            schedule:
              fixedDelay: %s
              enabled: true
            """.formatted(fixedDelay));
        Files.writeString(txDir.resolve("main.groovy"), """
            import com.bb_docs.hermitix.mock.server.job.JobRequestContext
            import com.bb_docs.hermitix.mock.server.job.JobResponseContext

            void execute(JobRequestContext request, JobResponseContext response) {
                new File('%s') << request.getAttribute('fireCount') + '\\n'
                response.setPayloadText('tick-' + request.getAttribute('fireCount'))
            }
            """.formatted(marker));
    }

    /** 重新打包 demo.zip（引擎扫描 zip 而非散目录）。 */
    private void repack() throws IOException {
        Path zipPath = scriptRootDir.resolve("demo.zip");
        try (var zf = new java.util.zip.ZipOutputStream(Files.newOutputStream(zipPath))) {
            try (var walk = Files.walk(scriptRootDir.resolve("demo"))) {
                for (Path f : walk.filter(Files::isRegularFile).toList()) {
                    zf.putNextEntry(new java.util.zip.ZipEntry(
                        scriptRootDir.resolve("demo").relativize(f).toString().replace('\\', '/')));
                    zf.write(Files.readAllBytes(f));
                    zf.closeEntry();
                }
            }
        }
    }

    private static int countLines(Path file) throws IOException {
        if (!Files.exists(file)) {
            return 0;
        }
        return (int) Files.readAllLines(file).stream().filter(l -> !l.isBlank()).count();
    }

    /** 轮询等待文件行数达到下限（首次执行需等 Groovy 冷编译，固定的 sleep 不可靠）。 */
    private static void awaitLines(Path file, int min, long timeoutMs) throws InterruptedException, IOException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (countLines(file) >= min) {
                return;
            }
            Thread.sleep(50);
        }
    }

    @Test
    @DisplayName("fixedRate 任务周期执行：3 秒内至少触发 2 次")
    void fixedRate_firesPeriodically() throws Exception {
        writeCounterJob("ticker", "1", "true");
        repack();

        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        scheduler.rebuildIfChanged();

        var states = scheduler.jobStates();
        assertEquals(1, states.size(), "应注册 1 个任务");
        assertTrue((boolean) states.get(0).get("scheduled"), "任务应被调度: " + states);

        Thread.sleep(3000);
        int count = countLines(tempRoot.resolve("ticker.count"));
        assertTrue(count >= 2, "3 秒内应至少触发 2 次，实际 " + count);
        assertTrue(count <= 6, "触发频率不应异常（1s 一次，3s 上限 6 次）: " + count);
    }

    @Test
    @DisplayName("enabled=false 任务注册但不执行")
    void disabledJob_notFired() throws Exception {
        writeCounterJob("paused", "1", "false");
        repack();

        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        scheduler.rebuildIfChanged();

        var states = scheduler.jobStates();
        assertEquals(1, states.size());
        assertFalse((boolean) states.get(0).get("scheduled"), "禁用任务不应调度: " + states);
        assertEquals(0, ((Number) states.get(0).get("fireCount")).intValue());

        Thread.sleep(1500);
        assertEquals(0, countLines(tempRoot.resolve("paused.count")), "禁用任务不应执行");
    }

    @Test
    @DisplayName("签名重建：任务脚本变更后重置节奏")
    void rebuildOnScriptChange() throws Exception {
        writeCounterJob("rebuild", "60", "true");   // 60s 一次（首次立即执行：initialDelay 0）
        repack();
        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        scheduler.rebuildIfChanged();
        awaitLines(tempRoot.resolve("rebuild.count"), 1, 5_000);
        assertEquals(1, countLines(tempRoot.resolve("rebuild.count")), "首次应立即执行 1 次");

        // 变更脚本（mtime 变化）→ 签名变化 → 重建（新句柄再次立即执行）
        Thread.sleep(50);
        Files.writeString(scriptRootDir.resolve("demo").resolve("rebuild").resolve("transaction.yaml"),
            """
            main: main.groovy
            entry: execute
            schedule:
              fixedRate: 120
              enabled: true
            """);
        repack();
        engine.scanAll();
        scheduler.rebuildIfChanged();

        awaitLines(tempRoot.resolve("rebuild.count"), 2, 5_000);
        assertEquals(2, countLines(tempRoot.resolve("rebuild.count")),
            "重建后新句柄应再立即执行 1 次（共 2 次）");
        var states = scheduler.jobStates();
        assertTrue(((String) states.get(0).get("schedule")).contains("120"),
            "调度定义应更新: " + states);
    }

    @Test
    @DisplayName("签名按对象引用判等：同对象恒等、不同对象必不等（identityHashCode 不保证后者）")
    void signatureUsesIdentityNotHashCode() throws Exception {
        // 背景：旧实现用 System.identityHashCode(tx) 作签名。该值**可能**碰撞
        // （JVM 不保证唯一），碰撞 ⇒ 交易已重建却判"未变化" ⇒ 脚本更新后仍跑旧逻辑。
        //
        // ⚠️ 诚实的边界：哈希碰撞**无法在测试里稳定复现**（两个活跃对象的 identityHashCode
        // 几乎总是不同），所以本测试**不是该 bug 的回归守卫**——已验证把实现改回
        // identityHashCode 后它依然通过。它的价值是钉住**不变量**，防止将来有人把签名
        // 改成另一种"看似唯一实则不然"的判据（如用 mtime、用 name 字符串）时蒙混过关：
        //   同一对象重复取签名必须相同（否则每轮 rebuild 都误判"已变化"、固定频率被反复打断）；
        //   两个不同对象的签名必须相异（否则后者被当"未变化"、漏重排）。
        writeCounterJob("idA", "60", "false");
        writeCounterJob("idB", "60", "false");
        repack();
        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));

        var a = txIn(engine, "idA");
        var b = txIn(engine, "idB");
        assertNotSame(a, b, "应是两个不同交易对象");

        var same = signaturesOf(scheduler, a, a);
        assertEquals(same.get(0), same.get(1), "同一对象重复取签名必须相同（否则每轮误判已变化）");
        var diff = signaturesOf(scheduler, a, b);
        assertNotEquals(diff.get(0), diff.get(1),
            "两个不同对象的签名必须相异（identityHashCode 不保证这一点）");

        scheduler.rebuildIfChanged();
        scheduler.rebuildIfChanged();
        assertEquals(2, scheduler.jobStates().size(), "两个任务都应注册: " + scheduler.jobStates());
    }

    /**
     * 身份键表必须随交易重建回收：否则每改一次脚本、旧 `JobTransaction` 就被永久留在
     * `identityKeys` 里（键 + 旧交易对象都留得住），长时间热加载会缓慢涨内存。
     *
     * <p>这个泄漏是**签名改用引用判等时引入的**（旧实现取 `identityHashCode` 无需持表）。
     */
    @Test
    @DisplayName("身份键表回收：交易重建后旧条目不得残留")
    void identityKeysArePruned() throws Exception {
        writeCounterJob("prune", "60", "true");
        repack();
        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        scheduler.rebuildIfChanged();

        int before = identityKeyCount(scheduler);
        assertTrue(before >= 1, "首次注册后应有身份键: " + before);

        // 改脚本 → 引擎重建该交易（新对象）→ 旧条目应被回收，不该只增不减
        for (int i = 0; i < 3; i++) {
            Thread.sleep(30);
            Files.writeString(scriptRootDir.resolve("demo").resolve("prune").resolve("main.groovy"),
                "void execute(a, b) { /* rev %d */ }".formatted(i));
            repack();
            engine.scanAll();
            scheduler.rebuildIfChanged();
        }
        int after = identityKeyCount(scheduler);
        assertEquals(before, after,
            "三次重建后身份键数应保持不变（" + before + "），实得 " + after + " —— 旧交易未被回收");
    }

    /** 取调度器 identityKeys 表的尺寸（反射；改名/移除则测试失败并提示同步）。 */
    private static int identityKeyCount(JobScheduler scheduler) {
        try {
            var f = JobScheduler.class.getDeclaredField("identityKeys");
            f.setAccessible(true);
            return ((java.util.Map<?, ?>) f.get(scheduler)).size();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("取不到 identityKeys 字段（改名/移除？回收断言需可验证）", e);
        }
    }

    /** 取组内指定交易的实例。 */
    private static JobGroovyScriptEngine.JobTransaction txIn(JobGroovyScriptEngine engine, String txName) {
        for (var g : engine.allGroups()) {
            for (var tx : g.transactions.values()) {
                if (tx.getName().equals(txName)) {
                    return (JobGroovyScriptEngine.JobTransaction) tx;
                }
            }
        }
        throw new IllegalStateException("找不到交易: " + txName);
    }

    /**
     * 直接取调度器为这两个交易算出的内部签名（反射私有 identityKey）。
     *
     * <p>反射私有成员只为"把内部判据钉成可执行断言"——若 identityKey 改名/移除，
     * 本测试失败并提示同步，而不是默默地不再校验任何东西。
     */
    private static List<String> signaturesOf(JobScheduler scheduler,
                                             JobGroovyScriptEngine.JobTransaction a,
                                             JobGroovyScriptEngine.JobTransaction b) {
        try {
            var m = JobScheduler.class.getDeclaredMethod("identityKey", JobGroovyScriptEngine.JobTransaction.class);
            m.setAccessible(true);
            return List.of((String) m.invoke(scheduler, a), (String) m.invoke(scheduler, b));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("取 identityKey 失败（是否改名/移除？签名判据需可断言）", e);
        }
    }

    @Test
    @DisplayName("停用任务：重复扫描不抛异常（旧实现第二次 rebuildIfChanged 会 NPE）")
    void disabledJob_repeatedRebuildDoesNotThrow() throws Exception {
        writeCounterJob("paused2", "1", "false");
        repack();

        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        scheduler.rebuildIfChanged();
        // 旧实现：第二次对比签名（身份哈希 vs "disabled"）不相等 → cancel(null future) → NPE
        assertDoesNotThrow(() -> scheduler.rebuildIfChanged(), "重复扫描不应抛异常");
        assertDoesNotThrow(() -> scheduler.rebuildIfChanged(), "重复扫描不应抛异常");

        var states = scheduler.jobStates();
        assertEquals(1, states.size(), "停用任务应稳定保留 1 条，不被反复重建");
        assertFalse((boolean) states.get(0).get("scheduled"));
    }

    @Test
    @DisplayName("cron 任务：fireCount 逐次累加（旧实现每次重排句柄恒为 1）")
    void cronJob_fireCountAccumulates() throws Exception {
        writeCronJob("cronny", "*/1 * * * * *");   // 每秒
        repack();

        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        scheduler.rebuildIfChanged();

        Thread.sleep(3200);
        int count = countLines(tempRoot.resolve("cronny.count"));
        assertTrue(count >= 2, "cron 每秒触发，3 秒内应至少 2 次，实际 " + count);
        int fireCount = ((Number) scheduler.jobStates().get(0).get("fireCount")).intValue();
        assertTrue(fireCount >= 2, "fireCount 应逐次累加（旧实现恒为 1），实际 " + fireCount);
    }

    @Test
    @DisplayName("fixedRate 非法(0)：该任务不调度，且不拖垮其它任务的调度")
    void zeroFixedRate_doesNotBreakOthers() throws Exception {
        writeCounterJob("bad", "0", "true");     // fixedRate=0 ⇒ 非法
        writeCounterJob("good", "60", "true");   // 合法
        repack();

        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        // 旧实现：调度 bad 时 scheduleAtFixedRate 抛异常，整轮重建中断 ⇒ good 不被调度
        assertDoesNotThrow(scheduler::rebuildIfChanged, "非法固定频率不应拖垮整轮重建");

        java.util.Map<String, Map<String, Object>> byJob = new java.util.HashMap<>();
        scheduler.jobStates().forEach(s -> byJob.put((String) s.get("job"), s));
        assertFalse((boolean) byJob.get("demo/bad").get("scheduled"), "fixedRate=0 不应被调度");
        assertTrue((boolean) byJob.get("demo/good").get("scheduled"), "合法任务仍应被调度");

        Thread.sleep(500);
        awaitLines(tempRoot.resolve("good.count"), 1, 5_000);
        assertEquals(1, countLines(tempRoot.resolve("good.count")), "合法任务应立即执行一次");
        assertEquals(0, countLines(tempRoot.resolve("bad.count")), "非法任务不应执行");
    }

    @Test
    @DisplayName("fixedDelay 任务：周期执行（fireCount 累加）")
    void fixedDelay_firesPeriodically() throws Exception {
        writeDelayJob("delayer", "1");
        repack();

        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        scheduler.rebuildIfChanged();
        assertTrue((boolean) scheduler.jobStates().get(0).get("scheduled"), "fixedDelay 应被调度");

        awaitLines(tempRoot.resolve("delayer.count"), 2, 5_000);
        assertTrue(countLines(tempRoot.resolve("delayer.count")) >= 2, "fixedDelay 应周期执行");
    }

    @Test
    @DisplayName("shutdown 后调度停止、任务表清空")
    void shutdownStops() throws Exception {
        writeCounterJob("s", "1", "true");
        repack();
        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        scheduler.rebuildIfChanged();
        awaitLines(tempRoot.resolve("s.count"), 1, 5_000);
        assertFalse(scheduler.jobStates().isEmpty(), "应先有任务");

        scheduler.shutdown();
        assertTrue(scheduler.jobStates().isEmpty(), "shutdown 后应清空任务表");
    }

    @Test
    @DisplayName("无 schedule 节的交易被拒注册")
    void missingSchedule_rejected() throws Exception {
        Path txDir = scriptRootDir.resolve("demo").resolve("noSchedule");
        Files.createDirectories(txDir);
        Files.writeString(txDir.resolve("transaction.yaml"), "main: main.groovy\nentry: execute\n");
        Files.writeString(txDir.resolve("main.groovy"), "void execute(a, b) {}\n");
        repack();

        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        List<Map<String, Object>> states = scheduler.rebuildIfChanged();

        assertEquals(0, states.size(), "无 schedule 的交易不应注册: " + states);
    }

    @Test
    @DisplayName("cron 非法：注册但不调度（不抛异常、不执行）")
    void invalidCron_notScheduled() throws Exception {
        writeCronJob("badcron", "definitely-not-a-cron");
        repack();
        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        List<Map<String, Object>> states = scheduler.rebuildIfChanged();

        Path marker = tempRoot.resolve("badcron.count");
        Thread.sleep(600);
        assertEquals(0, countLines(marker), "非法 cron 不应执行");
        assertTrue(states.stream().anyMatch(s -> "demo/badcron".equals(s.get("job"))),
            "非法 cron 的任务应仍注册: " + states);
        assertTrue(states.stream().filter(s -> "demo/badcron".equals(s.get("job")))
                .noneMatch(s -> Boolean.TRUE.equals(s.get("scheduled"))),
            "非法 cron 不应被调度: " + states);
    }

    @Test
    @DisplayName("fixedDelay 非正数：注册但不调度")
    void fixedDelayNonPositive_notScheduled() throws Exception {
        writeDelayJob("d0", "0");
        repack();
        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        scheduler.rebuildIfChanged();

        Path marker = tempRoot.resolve("d0.count");
        Thread.sleep(600);
        assertEquals(0, countLines(marker), "fixedDelay<=0 不应执行");
    }

    @Test
    @DisplayName("schedule 节点存在但未指定 cron/fixedRate/fixedDelay：注册但不调度")
    void emptyScheduleNotScheduled() throws Exception {
        Path txDir = scriptRootDir.resolve("demo").resolve("empty");
        Files.createDirectories(txDir);
        Files.writeString(txDir.resolve("transaction.yaml"),
            "main: main.groovy\nentry: execute\nschedule:\n  enabled: true\n");
        Files.writeString(txDir.resolve("main.groovy"), "void execute(a, b) {}\n");
        repack();
        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        List<Map<String, Object>> states = scheduler.rebuildIfChanged();

        assertTrue(states.stream().anyMatch(s -> "demo/empty".equals(s.get("job"))), "应仍注册: " + states);
        assertTrue(states.stream().filter(s -> "demo/empty".equals(s.get("job")))
            .noneMatch(s -> Boolean.TRUE.equals(s.get("scheduled"))), "定义无效不应被调度");
    }

    @Test
    @DisplayName("cron 无法命中未来（2 月 30 日）：注册但不调度、不死循环")
    void impossibleCronNotScheduled() throws Exception {
        writeCronJob("imp", "0 0 0 30 2 ?");
        repack();
        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        List<Map<String, Object>> states = scheduler.rebuildIfChanged();

        assertTrue(states.stream().anyMatch(s -> "demo/imp".equals(s.get("job"))), "应仍注册: " + states);
        assertTrue(states.stream().filter(s -> "demo/imp".equals(s.get("job")))
            .noneMatch(s -> Boolean.TRUE.equals(s.get("scheduled"))), "无法命中未来不应被调度");
    }

    @Test
    @DisplayName("schedule 值写成空白串：视为未声明、不调度")
    void blankScheduleValuesTreatedAsAbsent() throws Exception {
        Path txDir = scriptRootDir.resolve("demo").resolve("blank");
        Files.createDirectories(txDir);
        Files.writeString(txDir.resolve("transaction.yaml"),
            "main: main.groovy\nentry: execute\nschedule:\n  fixedRate: \"\"\n  fixedDelay: \"  \"\n  enabled: true\n");
        Files.writeString(txDir.resolve("main.groovy"), "void execute(a, b) {}\n");
        repack();
        engine = new JobGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        List<Map<String, Object>> states = scheduler.rebuildIfChanged();

        assertTrue(states.stream().anyMatch(s -> "demo/blank".equals(s.get("job"))), "应仍注册: " + states);
        assertTrue(states.stream().filter(s -> "demo/blank".equals(s.get("job")))
            .noneMatch(s -> Boolean.TRUE.equals(s.get("scheduled"))), "空白串应视为未声明、不调度");
    }
}