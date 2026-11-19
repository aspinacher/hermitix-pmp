package com.bb_docs.hermitix.orbit.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * **外部进程**版压测引擎：照 `jmcmd.bat` 的做法起一个
 * `java -jar ApacheJMeter.jar -n -t script.jmx -l result.jtl`，用**可配置的 JDK 与 JMeter 安装**
 * （见 {@link JMeterInstall}），于是**能更换 JMeter 版本与 JDK 版本**而不用重打 agent。
 *
 * <p>与内嵌引擎（{@link JMeterRunner}）的关系：对外是同一个 {@link JMeterEngine}——同样产出
 * {@link JMeterRunner.Result}、同样经 {@link JMeterRunner#CURRENT} 暴露停止句柄（这里 stop() = **杀子进程**）、
 * 同样从 JTL 尾部算进度、同样用 {@link JtlAggregator} 聚合。区别只在「在谁的 JVM 里跑」。</p>
 *
 * <p><b>结果输出（后端监听器）外部引擎同样支持</b>：把平台统一的 resultSink 配置经
 * {@link JmxRewriter#injectBackendListener} **注入成 JMX 里的 BackendListener 元件**。sink 实现类
 * （`HermitixBackendListenerClient`）由 `hermitix-orbit-jmeter-plugin.jar` 提供，**需由部署方放进外部 JMeter 的
 * `lib/ext`**（见 `services/jmeter-plugin` 说明——这是外部引擎的部署前置，不是 agent 能代劳的）。
 * 插件未集成时 JMeter 报 class not found——只记告警，压测本身照跑（旁路）。</p>
 */
final class ExternalJMeterRunner implements JMeterEngine {

    private static final System.Logger LOG = System.getLogger(ExternalJMeterRunner.class.getName());

    private final AgentConfig config;

    ExternalJMeterRunner(AgentConfig config) {
        this.config = config;
    }

    @Override
    public JMeterRunner.Result run(JMeterRunner.Task task, Consumer<JMeterRunner.Progress> onProgress,
                                   long progressIntervalMs) throws Exception {
        JMeterInstall install = JMeterInstall.resolve(config, task.jmeterVersion, task.jdkVersion);
        // 结果输出（后端监听器）**外部引擎同样支持**：把平台统一的结果输出配置**注入成 JMX 里的
        // BackendListener 元件**（JmxRewriter，顺带清掉脚本自带的）。sink 实现类由
        // hermitix-orbit-jmeter-plugin.jar 提供，**需由部署方放进外部 JMeter 的 lib/ext**（见 services/jmeter-plugin）。
        // 插件未集成时 JMeter 报 class not found —— 记告警，压测本身照跑（旁路）。
        Path workDir = Files.createTempDirectory("exec-" + task.executionId);
        try {
            // JMX 与参数化文件放同目录（JMX 里的相对引用 ./users.csv 天然成立），并套上压力参数 / 变量 / 域名绑定
            Path jmxFile = workDir.resolve("script.jmx");
            Files.write(jmxFile, task.jmxContent);
            for (var entry : task.dataFiles.entrySet()) {
                Files.write(workDir.resolve(entry.getKey()), entry.getValue());
            }
            byte[] rewritten = JmxRewriter.rewrite(Files.readAllBytes(jmxFile), task.groups, task.env, task.dns);
            if (!task.resultSink.isEmpty()) {
                rewritten = JmxRewriter.injectBackendListener(rewritten, task.resultSink);
                LOG.log(System.Logger.Level.INFO, "外部引擎注入结果输出监听器：{0} → {1}",
                        task.resultSink.get("sinkType"), task.resultSink.get("endpoint"));
            }
            Files.write(jmxFile, rewritten);

            Path jtl = workDir.resolve("result.jtl");
            Path log = workDir.resolve("jmeter.log");
            Path stdout = workDir.resolve("jmeter-stdout.log");
            List<String> command = install.command(jmxFile, jtl, log, task.logLevel, config.jmeterHeap, null);
            LOG.log(System.Logger.Level.INFO, "外部 JMeter 启动（JMeter {0} / JDK {1}）：{2}",
                    install.jmeterHome, install.jdkHome, String.join(" ", command));

            Process process = new ProcessBuilder(command)
                    .directory(workDir.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(stdout.toFile())
                    .start();
            long startedAt = System.currentTimeMillis();
            long plannedMs = JMeterRunner.plannedDurationMs(task);
            AtomicBoolean stopRequested = new AtomicBoolean();
            JMeterRunner.CURRENT.set(new JMeterRunner.Handle() {
                @Override
                public Path jtl() {
                    return jtl;
                }

                @Override
                public void stop() {
                    stopRequested.set(true);
                    killTree(process);
                }
            });
            try {
                long lastProgressAt = 0;
                while (process.isAlive()) {
                    if (onProgress != null && progressIntervalMs > 0
                            && System.currentTimeMillis() - lastProgressAt >= progressIntervalMs) {
                        lastProgressAt = System.currentTimeMillis();
                        onProgress.accept(JMeterRunner.snapshot(jtl, startedAt, plannedMs));
                    }
                    Thread.sleep(500);
                }
                int exitCode = process.exitValue();
                JMeterRunner.Result result = JtlAggregator.aggregate(jtl);
                result.durationMs = System.currentTimeMillis() - startedAt;
                if (stopRequested.get()) {
                    result.status = "STOPPED";
                } else if (exitCode != 0 && sampleCount(result) == 0) {
                    // 子进程非零退出且一个样本都没有 → 多半是脚本 / 环境问题；日志在 jmeter.log 与 jmeter-stdout.log
                    LOG.log(System.Logger.Level.WARNING, "外部 JMeter 退出码 {0}（无样本）；见 {1} / {2}",
                            exitCode, log, stdout);
                    result.status = "FAILED";
                }
                return result;
            } finally {
                JMeterRunner.CURRENT.set(new JMeterRunner.NoHandle());
            }
        } finally {
            JMeterRunner.deleteRecursively(workDir);
        }
    }

    private static long sampleCount(JMeterRunner.Result result) {
        Object total = result.metrics.get("totalSamples");
        return total instanceof Number number ? number.longValue() : 0L;
    }

    /** 结束子进程（含其后代）：先温和 destroy，10 秒不退再强杀。 */
    private static void killTree(Process process) {
        process.descendants().forEach(ProcessHandle::destroy);
        process.destroy();
        try {
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }
}
