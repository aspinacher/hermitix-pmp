package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.PerformanceService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface PerfScriptJpaRepository extends JpaRepository<PerformanceEntities.PerfScriptEntity, String> {
}

interface ScenarioJpaRepository extends JpaRepository<PerformanceEntities.ScenarioEntity, String> {
}

interface ScenarioRunJpaRepository extends JpaRepository<PerformanceEntities.ScenarioRunEntity, String> {

    List<PerformanceEntities.ScenarioRunEntity> findByScenarioCode(String scenarioCode);
}

interface MonitorSampleJpaRepository extends JpaRepository<PerformanceEntities.MonitorSampleEntity, String> {

    List<PerformanceEntities.MonitorSampleEntity> findByRunId(String runId);
}

interface PerfReportJpaRepository extends JpaRepository<PerformanceEntities.PerfReportEntity, String> {

    List<PerformanceEntities.PerfReportEntity> findByRunId(String runId);
}

/**
 * QA-48：性能域 JPA 适配器（Q1 模式扩展；五聚合）。
 * 启用开关：hermitix.persistence.performance=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.performance", havingValue = "jpa")
public class PerformanceJpaAdapter implements PerformanceService.Repository {

    private final PerfScriptJpaRepository scripts;
    private final ScenarioJpaRepository scenarios;
    private final ScenarioRunJpaRepository runs;
    private final MonitorSampleJpaRepository samples;
    private final PerfReportJpaRepository reports;

    public PerformanceJpaAdapter(PerfScriptJpaRepository scripts,
            ScenarioJpaRepository scenarios, ScenarioRunJpaRepository runs,
            MonitorSampleJpaRepository samples, PerfReportJpaRepository reports) {
        this.scripts = scripts;
        this.scenarios = scenarios;
        this.runs = runs;
        this.samples = samples;
        this.reports = reports;
    }

    @Override
    public Optional<PerformanceService.PerfScript> findScript(String code) {
        return scripts.findById(code).map(e -> new PerformanceService.PerfScript(
                e.code, e.name, e.dsl, PerformanceService.ScriptStatus.valueOf(e.status),
                e.validationError, e.author, e.at));
    }

    @Override
    public void putScript(PerformanceService.PerfScript script) {
        PerformanceEntities.PerfScriptEntity e = new PerformanceEntities.PerfScriptEntity();
        e.code = script.code();
        e.name = script.name();
        e.dsl = script.dsl();
        e.status = script.status().name();
        e.validationError = script.validationError();
        e.author = script.author();
        e.at = script.at();
        scripts.save(e);
    }

    @Override
    public Optional<PerformanceService.Scenario> findScenario(String code) {
        return scenarios.findById(code).map(e -> new PerformanceService.Scenario(
                e.code, e.name, e.scriptCode, e.threadCount, e.durationSeconds));
    }

    @Override
    public void putScenario(PerformanceService.Scenario scenario) {
        PerformanceEntities.ScenarioEntity e = new PerformanceEntities.ScenarioEntity();
        e.code = scenario.code();
        e.name = scenario.name();
        e.scriptCode = scenario.scriptCode();
        e.threadCount = scenario.threadCount();
        e.durationSeconds = scenario.durationSeconds();
        scenarios.save(e);
    }

    @Override
    public List<PerformanceService.ScenarioRun> runs(String scenarioCode) {
        return runs.findByScenarioCode(scenarioCode).stream()
                .map(e -> new PerformanceService.ScenarioRun(e.id, e.scenarioCode,
                        e.startedAt, e.finishedAt, e.trigger))
                .toList();
    }

    @Override
    public void putRun(PerformanceService.ScenarioRun run) {
        PerformanceEntities.ScenarioRunEntity e = new PerformanceEntities.ScenarioRunEntity();
        e.id = run.id();
        e.scenarioCode = run.scenarioCode();
        e.startedAt = run.startedAt();
        e.finishedAt = run.finishedAt();
        e.trigger = run.trigger();
        runs.save(e);
    }

    @Override
    public List<PerformanceService.MonitorSample> samples(String runId) {
        return samples.findByRunId(runId).stream()
                .map(e -> new PerformanceService.MonitorSample(e.id, e.runId, e.tps,
                        e.avgResponseMs, e.errorCount, e.at))
                .toList();
    }

    @Override
    public void putSample(PerformanceService.MonitorSample sample) {
        PerformanceEntities.MonitorSampleEntity e = new PerformanceEntities.MonitorSampleEntity();
        e.id = sample.id();
        e.runId = sample.runId();
        e.tps = sample.tps();
        e.avgResponseMs = sample.avgResponseMs();
        e.errorCount = sample.errorCount();
        e.at = sample.at();
        samples.save(e);
    }

    @Override
    public List<PerformanceService.PerfReport> reports(String runId) {
        return reports.findByRunId(runId).stream()
                .map(e -> new PerformanceService.PerfReport(e.code, e.runId, e.summary,
                        e.generatedAt, e.operator))
                .toList();
    }

    @Override
    public void putReport(PerformanceService.PerfReport report) {
        PerformanceEntities.PerfReportEntity e = new PerformanceEntities.PerfReportEntity();
        e.code = report.code();
        e.runId = report.runId();
        e.summary = report.summary();
        e.generatedAt = report.generatedAt();
        e.operator = report.operator();
        reports.save(e);
    }
}
