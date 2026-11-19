package com.bb_docs.hermitix.mock.server.job;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractServerStarter;
import com.bb_docs.hermitix.mock.server.engine.job.JobGroovyScriptEngine;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Job Server 启动器：定时任务挡板——交易组 zip 中每笔交易即一个定时任务，
 * 按 transaction.yaml 的 schedule（cron / fixedRate / fixedDelay）周期执行脚本。
 *
 * <p>典型场景：模拟日终批量触发、周期性利率/汇率推送、定时向被测系统发送消息。
 * 任务脚本无外部请求方，对外动作（HTTP 调用 / MQ 发送 / 写文件）由脚本自身实现。
 *
 * <p>本模式为纯调度器（不监听端口）。配置来自 application-jobServer.yaml：
 * <ul>
 *   <li>{@code hermitix.jobServer.scanIntervalSeconds} — 热加载扫描间隔（默认 5）</li>
 * </ul>
 */
public class JobServerStarter extends AbstractServerStarter {

    private final JobScheduler scheduler;
    private final ScheduledExecutorService scanTimer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "job-scan");
        t.setDaemon(true);
        return t;
    });

    public JobServerStarter() {
        int threads = config.getInt("hermitix.jobServer.threads", JobScheduler.defaultThreads());
        this.scheduler = new JobScheduler((JobGroovyScriptEngine) scriptEngine, metrics, threads);
    }

    @Override
    protected String profileKey() {
        return "jobServer";
    }

    @Override
    protected String serverName() {
        return "JOB";
    }

    @Override
    protected AbstractGroovyScriptEngine createScriptEngine() {
        return new JobGroovyScriptEngine(scriptDir);
    }

    @Override
    protected Runnable createBootstrap() {
        long scanInterval = config.getInt("hermitix.jobServer.scanIntervalSeconds", 5);
        return () -> {
            try {
                // 首次扫描 + 调度（引擎注册任务后调度器才能建立计划）
                ((JobGroovyScriptEngine) scriptEngine).scanAll();
                scheduler.rebuildIfChanged();
                if (scanInterval > 0) {
                    // 引擎热扫描后重建调度（签名对比，未变化不打断节奏）
                    scanTimer.scheduleWithFixedDelay(() -> {
                        try {
                            ((JobGroovyScriptEngine) scriptEngine).scanAll();
                            scheduler.rebuildIfChanged();
                        } catch (Exception e) {
                            log.warn("定时任务热扫描失败", e);
                        }
                    }, scanInterval, scanInterval, TimeUnit.SECONDS);
                    log.info("定时任务热扫描已启动（间隔 {}s）", scanInterval);
                }
                Thread.currentThread().join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.info("JOB 服务主线程中断");
            } catch (Exception e) {
                log.error("JOB 服务运行异常", e);
            }
        };
    }

    @Override
    protected void shutdown() {
        scanTimer.shutdownNow();
        scheduler.shutdown();
        // 引擎由基类 stop() 释放
    }

    /** 当前任务状态（观测用）。 */
    public List<Map<String, Object>> jobStates() {
        return scheduler.jobStates();
    }
}