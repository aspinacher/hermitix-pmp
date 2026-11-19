package com.bb_docs.hermitix.load.store;

import java.time.Instant;

/**
 * {@code run_records} 表的 insert 参数载体（可变）。
 *
 * <p>为什么不让 {@link RunRecord}（record）直接当 insert 参数：自增回填要由
 * Jdbc3KeyGenerator 往参数对象<b>写</b> {@code keyProperty} 指向的属性，而 record 组件
 * 没有 setter（hermitix-seed 2026-11-18 探针实测：{@code MetaObject.setValue("id", ...)}
 * 对 record 抛 {@code ReflectionException: There is no setter}）。故配一个可变载体：
 * XML {@code useGeneratedKeys="true" keyProperty="id"}，insert 执行后 id 回填进来，
 * record 本身保持不可变值对象（统一规范 §3）。
 *
 * <p>时间用 {@link Instant}（TIMESTAMP 列的通用承载，h2/MySQL 同语义）。
 */
public final class RunRecordInsert {

    private String scenario;
    private Instant startedAt;
    private double elapsedSec;
    private long iterations;
    private double tps;
    private double errorRate;
    private int exitCode;
    private String summary;

    /** insert 执行后由 MyBatis 回填的自增主键（XML keyProperty="id"）。 */
    private Long id;

    public RunRecordInsert(String scenario, Instant startedAt, double elapsedSec,
                           long iterations, double tps, double errorRate,
                           int exitCode, String summary) {
        this.scenario = scenario;
        this.startedAt = startedAt;
        this.elapsedSec = elapsedSec;
        this.iterations = iterations;
        this.tps = tps;
        this.errorRate = errorRate;
        this.exitCode = exitCode;
        this.summary = summary;
    }

    public String getScenario() { return scenario; }
    public void setScenario(String v) { this.scenario = v; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant v) { this.startedAt = v; }
    public double getElapsedSec() { return elapsedSec; }
    public void setElapsedSec(double v) { this.elapsedSec = v; }
    public long getIterations() { return iterations; }
    public void setIterations(long v) { this.iterations = v; }
    public double getTps() { return tps; }
    public void setTps(double v) { this.tps = v; }
    public double getErrorRate() { return errorRate; }
    public void setErrorRate(double v) { this.errorRate = v; }
    public int getExitCode() { return exitCode; }
    public void setExitCode(int v) { this.exitCode = v; }
    public String getSummary() { return summary; }
    public void setSummary(String v) { this.summary = v; }
    public Long getId() { return id; }
    public void setId(Long v) { this.id = v; }
}
