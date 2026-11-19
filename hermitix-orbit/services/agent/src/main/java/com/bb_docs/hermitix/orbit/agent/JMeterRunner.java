package com.bb_docs.hermitix.orbit.agent;

import org.apache.jmeter.engine.StandardJMeterEngine;
import org.apache.jmeter.save.SaveService;
import org.apache.jmeter.util.JMeterUtils;
import org.apache.jorphan.collections.HashTree;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * JMeter 执行器：把任务材料变成一次真实的压测。
 *
 * <p>引擎嵌进程（StandardJMeterEngine），不调 jmeter 命令行——少一层进程管理与环境依赖，
 * 执行机镜像里只要 JRE。**V1 单并发**是刻意的：JMeter 的静态状态（JMeterProperties /
 * SaveService）在同进程多引擎下不安全，先单并发跑通，多引擎验证后再放开。</p>
 *
 * <p>JMeter 初始化（搜索 bin 目录找 properties）只做一次——SaveService 的静态加载不可逆；
 * 之后每个任务只是 new 引擎、new HashTree，跑完即弃。任务工作目录按执行 id 隔离，
 * result.jtl 与日志都落在里面，跑完聚合后整目录删除。</p>
 */
final class JMeterRunner implements JMeterEngine {

    private static final System.Logger LOG = System.getLogger(JMeterRunner.class.getName());

    /** 执行材料（来自 claim 响应）：脚本 + 参数化文件 + 压力参数 + 环境变量 + 域名绑定 */
    static final class Task {
        final long executionId;
        final byte[] jmxContent;
        /** 参数化/扩展文件：文件名 → 内容（下载后放同目录，JMX 用相对名引用） */
        final Map<String, byte[]> dataFiles = new LinkedHashMap<>();
        /** 执行日志级别（场景「高级配置」里配，默认 ERROR）：跑之前落到 JMeter 的根 logger */
        String logLevel = "ERROR";
        /** 线程组压力参数：groupName → {users, rampUpSec, durationSec, loops, mode, onError} */
        final List<Map<String, Object>> groups;
        /** 场景环境变量（注入为 JMeter Properties：AGENT_ENV_ 前缀 + 全局变量表） */
        final Map<String, String> env;
        /** 域名绑定：domain → ip（注入 hosts 映射，V1 用 JMeter DNSManager 属性实现） */
        final Map<String, String> dns;
        /**
         * **结果输出（后端监听器）**配置：非空即启用——把压测样本实时写到外部数据源
         * （MySQL / MQ / InfluxDB，表结构可配置）。键与含义见
         * {@link com.bb_docs.hermitix.orbit.agent.sink.SampleWriterFactory}。
         */
        final Map<String, String> resultSink = new LinkedHashMap<>();
        /** 执行引擎版本选择（外部引擎用）：JMeter / JDK 的**安装目录名**；空 = 用执行机默认 */
        String jmeterVersion = "";
        String jdkVersion = "";

        Task(long executionId, byte[] jmxContent, List<Map<String, Object>> groups,
             Map<String, String> env, Map<String, String> dns) {
            this.executionId = executionId;
            this.jmxContent = jmxContent;
            this.groups = groups;
            this.env = env;
            this.dns = dns;
        }
    }

    /** 执行结果：聚合 JTL 得出的概览指标 + 逐取样器统计（形状对齐平台 ExecutionReportSave） */
    static final class Result {
        String status = "SUCCESS";
        long durationMs;
        final Map<String, Object> metrics = new LinkedHashMap<>();
        final List<Map<String, Object>> samplers = new ArrayList<>();
        final List<Map<String, Object>> errors = new ArrayList<>();
        /** **报错日志**（逐条失败样本；S-193）：`{t, sampler, level, message}`，`t` 是相对开始的毫秒偏移（封顶 1000） */
        final List<Map<String, Object>> logs = new ArrayList<>();
        /** **时间序列**（趋势图用）：按桶的 `{t, tps, rt, users, errors}`，`t` 是相对开始的毫秒偏移 */
        final List<Map<String, Object>> series = new ArrayList<>();
        /** 序列的桶宽（毫秒）：前端据此标注时间轴 */
        long bucketMs;
    }

    private static volatile boolean initialized;

    /** JMeter 静态初始化：Maven 的 jar 不带 bin/（在二进制分发包里），三个 properties
     *  已随 agent 资源分发（app/backend/src/main/resources/jmeter-bin/），解到临时目录当 JMeter home。只做一次。 */
    private static synchronized void initJMeter() {
        if (initialized) {
            return;
        }
        try {
            Path home = Files.createTempDirectory("jmeter-home");
            Path bin = home.resolve("bin");
            Files.createDirectories(bin);
            copyResource(bin, "jmeter-bin/saveservice.properties", "saveservice.properties");
            copyResource(bin, "jmeter-bin/jmeter.properties", "jmeter.properties");
            copyResource(bin, "jmeter-bin/upgrade.properties", "upgrade.properties");
            JMeterUtils.setJMeterHome(home.toString());
            JMeterUtils.loadJMeterProperties(bin.resolve("jmeter.properties").toString());
            JMeterUtils.initLocale();
            SaveService.loadProperties();
            initialized = true;
        } catch (Exception failure) {
            throw new IllegalStateException("JMeter 初始化失败：" + failure, failure);
        }
    }

    private static void copyResource(Path bin, String resource, String targetName) throws Exception {
        try (InputStream source = JMeterRunner.class.getResourceAsStream("/" + resource)) {
            if (source == null) {
                throw new IllegalStateException("agent jar 里缺 /" + resource);
            }
            Files.copy(source, bin.resolve(targetName));
        }
    }

    /** 进行中的执行句柄：进度读 JTL 尾部、停止调引擎——由 ExecutionFlow 持有并驱动 */
    interface Handle {
        /** JTL 文件（聚合/进度读它） */
        Path jtl();

        /** 请求引擎停止（幂等；引擎不在跑则无操作） */
        void stop();
    }

    /** 进度快照：pct + 活跃线程/TPS/错误数（由进度循环上报平台） */
    static final class Progress {
        int pct;
        long activeThreads;
        double tps;
        long errorCount;
    }

    /**
     * 跑一次任务：写工作目录 → 改写 JMX 的线程组参数 → 引擎执行 → 聚合 result.jtl。
     *
     * <p>执行期通过 {@code onProgress} 回调推进度（每 {@code progressIntervalMs} 一次，
     * 从 JTL 尾部增量算活跃线程/TPS/错误数）；停止指令经 {@link #CURRENT} 句柄进入——
     * 心跳线程发现平台把执行置为 STOPPED 时调它的 stop()。聚合在引擎结束后做：
     * 进度给页面看（粗、实时），报告给库存（准、终态）。</p>
     *
     * @throws Exception 引擎失败/脚本非法（调用方按 FAILED 回传，不抛出进程）
     */
    @Override
    public Result run(Task task, java.util.function.Consumer<Progress> onProgress,
                      long progressIntervalMs) throws Exception {
        initJMeter();
        applyLogLevel(task.logLevel);
        Path workDir = Files.createTempDirectory("exec-" + task.executionId);
        BackendSinkListener sink = null;
        try {
            // JMX 与参数化文件放同目录：JMX 里的相对路径引用（./users.csv）天然成立
            Path jmxFile = workDir.resolve("script.jmx");
            Files.write(jmxFile, task.jmxContent);
            for (Map.Entry<String, byte[]> entry : task.dataFiles.entrySet()) {
                Files.write(workDir.resolve(entry.getKey()), entry.getValue());
            }

            byte[] rewritten = JmxRewriter.rewrite(Files.readAllBytes(jmxFile), task.groups, task.env, task.dns);
            Files.write(jmxFile, rewritten);

            HashTree testTree = SaveService.loadTree(jmxFile.toFile());
            Path jtl = workDir.resolve("result.jtl");
            ResultCollectorHook hook = new ResultCollectorHook(jtl);
            testTree.add(testTree.getArray()[0], hook.collector());

            // 结果输出（后端监听器）：配置了才挂——把样本实时写到 MySQL / MQ / InfluxDB。
            // 挂失败（如连不上目标库）也不挡压测：这是旁路，压测本身照跑。
            if (!task.resultSink.isEmpty()) {
                try {
                    sink = new BackendSinkListener(task.resultSink);
                    sink.setName("Hermitix 结果输出");
                    testTree.add(testTree.getArray()[0], sink);
                } catch (Exception failure) {
                    LOG.log(System.Logger.Level.WARNING, "结果输出初始化失败（忽略，压测继续）：{0}",
                            failure.toString());
                    sink = null;
                }
            }

            StandardJMeterEngine engine = new StandardJMeterEngine();
            engine.configure(testTree);
            long startedAt = System.currentTimeMillis();
            java.util.concurrent.atomic.AtomicBoolean stopRequested = new java.util.concurrent.atomic.AtomicBoolean();
            // 注册当前句柄：心跳线程发现平台 STOPPED 时调 stop()（引擎停止后循环自然退出）
            CURRENT.set(new Handle() {
                @Override
                public Path jtl() {
                    return jtl;
                }

                @Override
                public void stop() {
                    stopRequested.set(true);
                    engine.stopTest();
                }
            });
            try {
                engine.runTest();

                // 进度循环：引擎 isActive() 轮询（500ms 一拍）+ 读 JTL 尾部推进度 +
                // 停止信号复查（心跳线程置的标志，这里兜底再停一次）
                long plannedMs = plannedDurationMs(task);
                while (engine.isActive()) {
                    if (stopRequested.get()) {
                        engine.stopTest();
                    }
                    if (onProgress != null && progressIntervalMs > 0
                            && System.currentTimeMillis() - lastProgressAt >= progressIntervalMs) {
                        lastProgressAt = System.currentTimeMillis();
                        onProgress.accept(snapshot(jtl, startedAt, plannedMs));
                    }
                    Thread.sleep(500);
                }
            } finally {
                CURRENT.set(new NoHandle());
            }
            Result result = JtlAggregator.aggregate(jtl);
            result.durationMs = System.currentTimeMillis() - startedAt;
            if (stopRequested.get()) {
                // 被停止的执行按 STOPPED 回传（区别于自然结束的 SUCCESS/DONE）
                result.status = "STOPPED";
            }
            return result;
        } finally {
            if (sink != null) {
                try {
                    sink.close();
                } catch (Exception ignored) {
                    /* 结果输出的收尾失败不影响压测结果 */
                }
            }
            deleteRecursively(workDir);
        }
    }

    /** 计划时长（ms）：线程组 DURATION 模式取最大时长；ITERATION 模式按 loops×样本延迟无法预知，用 0（进度按样本驱动） */
    /**
     * 按场景「高级配置」的**日志级别**调 JMeter 的根 logger（默认 ERROR，JMeter 的默认）。
     *
     * <p>JMeter 5.x 用 Log4j2：这里**两种机制都设**——`log_level.*` 属性（JMeter 自己的初始化会读）与
     * Log4j2 的根级别（立即生效）；取不到 Log4j2 类时（裁剪过的运行环境）只记一条日志，不挡执行。</p>
     */
    private static void applyLogLevel(String level) {
        String normalized = level == null || level.isBlank() ? "ERROR" : level.trim().toUpperCase(Locale.ROOT);
        try {
            JMeterUtils.setProperty("log_level.jmeter", normalized);
            JMeterUtils.setProperty("log_level", normalized);
            org.apache.logging.log4j.core.config.Configurator.setRootLevel(
                    org.apache.logging.log4j.Level.toLevel(normalized, org.apache.logging.log4j.Level.ERROR));
            LOG.log(System.Logger.Level.INFO, "执行日志级别已设为 {0}", normalized);
        } catch (Throwable failure) {
            LOG.log(System.Logger.Level.WARNING, "设置执行日志级别失败（忽略，按默认 ERROR 跑）：{0}",
                    failure.toString());
        }
    }

    static long plannedDurationMs(Task task) {
        long max = 0;
        for (Map<String, Object> group : task.groups) {
            Object duration = group.get("durationSec");
            if (duration instanceof Number number && "DURATION".equalsIgnoreCase(
                    String.valueOf(group.get("mode")))) {
                max = Math.max(max, number.longValue() * 1000L);
            }
        }
        return max;
    }

    private static volatile long lastProgressAt;

    /** 从 JTL 尾部算进度快照（活跃线程按 label 并发近似、TPS 按最近 10s 窗口样本数） */
    static Progress snapshot(Path jtl, long startedAt, long plannedMs) {
        Progress progress = new Progress();
        try {
            JtlAggregator.tailStats(jtl, tail -> {
                progress.activeThreads = tail.activeThreads;
                progress.tps = tail.recentTps;
                progress.errorCount = tail.errors;
                long elapsed = System.currentTimeMillis() - startedAt;
                progress.pct = plannedMs > 0
                        ? (int) Math.min(100, elapsed * 100 / plannedMs)
                        : (tail.samples > 0 ? 99 : 0);
            });
        } catch (Exception ignored) {
            /* 进度算不出来就跳过这一轮（下一轮再试），不影响执行 */
        }
        return progress;
    }

    static final class NoHandle implements Handle {
        @Override
        public Path jtl() {
            return null;
        }

        @Override
        public void stop() {
            /* 没有进行中的执行，停止即无操作 */
        }
    }

    /** 当前进行中的执行句柄（null = 空闲）——心跳线程据此发停止指令 */
    static final java.util.concurrent.atomic.AtomicReference<Handle> CURRENT =
            new java.util.concurrent.atomic.AtomicReference<>(new NoHandle());

    static void deleteRecursively(Path root) {
        try {
            Files.walk(root)
                    .sorted((a, b) -> b.getNameCount() - a.getNameCount())
                    .map(Path::toFile)
                    .forEach(File::delete);
        } catch (Exception ignored) {
            /* 清理失败不影响结果（临时目录在系统 temp 下） */
        }
    }
}
