package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.PerformanceService.MonitorSample;
import cn.hermitix.pmp.testing.PerformanceService.PerfReport;
import cn.hermitix.pmp.testing.PerformanceService.PerfScript;
import cn.hermitix.pmp.testing.PerformanceService.RejectedException;
import cn.hermitix.pmp.testing.PerformanceService.RejectedException.Reason;
import cn.hermitix.pmp.testing.PerformanceService.Repository;
import cn.hermitix.pmp.testing.PerformanceService.Scenario;
import cn.hermitix.pmp.testing.PerformanceService.ScenarioRun;
import cn.hermitix.pmp.testing.PerformanceService.ScriptStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PerformanceServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryRepository repository = new InMemoryRepository();
    private PerformanceService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, PerfScript> scripts = new LinkedHashMap<>();
        private final Map<String, Scenario> scenarios = new LinkedHashMap<>();
        private final Map<String, List<ScenarioRun>> runs = new LinkedHashMap<>();
        private final Map<String, List<MonitorSample>> samples = new LinkedHashMap<>();
        private final Map<String, List<PerfReport>> reports = new LinkedHashMap<>();

        @Override
        public Optional<PerfScript> findScript(String code) {
            return Optional.ofNullable(scripts.get(code));
        }

        @Override
        public void putScript(PerfScript script) {
            scripts.put(script.code(), script);
        }

        @Override
        public Optional<Scenario> findScenario(String code) {
            return Optional.ofNullable(scenarios.get(code));
        }

        @Override
        public void putScenario(Scenario scenario) {
            scenarios.put(scenario.code(), scenario);
        }

        @Override
        public List<ScenarioRun> runs(String scenarioCode) {
            return List.copyOf(runs.getOrDefault(scenarioCode, List.of()));
        }

        @Override
        public void putRun(ScenarioRun run) {
            runs.computeIfAbsent(run.scenarioCode(), k -> new ArrayList<>()).add(run);
        }

        @Override
        public List<MonitorSample> samples(String runId) {
            return List.copyOf(samples.getOrDefault(runId, List.of()));
        }

        @Override
        public void putSample(MonitorSample sample) {
            samples.computeIfAbsent(sample.runId(), k -> new ArrayList<>()).add(sample);
        }

        @Override
        public List<PerfReport> reports(String runId) {
            return List.copyOf(reports.getOrDefault(runId, List.of()));
        }

        @Override
        public void putReport(PerfReport report) {
            reports.computeIfAbsent(report.runId(), k -> new ArrayList<>()).add(report);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new PerformanceService(repository, NOW);
        service.saveScript("PS-1", "登录压测", "threads(10) ramp(5)", "zhangqm",
                dsl -> true);
        service.createScenario("SC-1", "登录场景", "PS-1", 10, 300);
    }

    @Test
    @DisplayName("反例：校验失败脚本禁生效（SCRIPT_VALIDATION_FAILED——状态留草稿）")
    void invalidScriptNotEffective() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.saveScript("PS-BAD", "坏脚本", "invalid dsl", "zhangqm",
                        dsl -> false));
        assertEquals(Reason.SCRIPT_VALIDATION_FAILED, failure.reason());
        assertEquals(ScriptStatus.DRAFT,
                repository.findScript("PS-BAD").orElseThrow().status());
        // 未生效脚本禁编排
        RejectedException notEffective = assertThrows(RejectedException.class,
                () -> service.createScenario("SC-BAD", "坏场景", "PS-BAD", 10, 60));
        assertEquals(Reason.SCRIPT_NOT_EFFECTIVE, notEffective.reason());
    }

    @Test
    @DisplayName("正例：编排可重复触发（同编排多次执行产生多条记录）")
    void scenarioRepeatable() throws Exception {
        ScenarioRun run1 = service.run("SC-1", "manual");
        ScenarioRun run2 = service.run("SC-1", "schedule");
        assertEquals(2, service.runs("SC-1").size());
        assertTrue(run2.startedAt().equals(run1.startedAt()) ||
                run2.startedAt().isAfter(run1.startedAt()));
    }

    @Test
    @DisplayName("反例：监控孤样本拒（MONITOR_ORPHAN——锚定不存在的执行）")
    void orphanMonitorRejected() throws Exception {
        service.run("SC-1", "manual");
        RejectedException orphan = assertThrows(RejectedException.class,
                () -> service.recordMonitor("MS-X", "SC-1/run-99", 100, 50, 0));
        assertEquals(Reason.MONITOR_ORPHAN, orphan.reason());
    }

    @Test
    @DisplayName("正例：监控锚定真实执行（一致）")
    void monitorAnchorsRun() throws Exception {
        ScenarioRun run = service.run("SC-1", "manual");
        MonitorSample sample = service.recordMonitor("MS-1", run.id(), 100, 50, 0);
        assertEquals(run.id(), sample.runId());
        assertEquals(1, service.samples(run.id()).size());
    }

    @Test
    @DisplayName("反例：报告只能由真实执行记录生成（REPORT_WITHOUT_EXECUTION）")
    void reportRequiresExecution() {
        RejectedException noRun = assertThrows(RejectedException.class,
                () -> service.generateReport("RPT-X", "SC-1/run-99", "summary", "lisi"));
        assertEquals(Reason.REPORT_WITHOUT_EXECUTION, noRun.reason());
    }

    @Test
    @DisplayName("正例：报告锚定真实执行（有执行记录即生成）")
    void reportFromRealRun() throws Exception {
        ScenarioRun run = service.run("SC-1", "manual");
        service.recordMonitor("MS-1", run.id(), 100, 50, 0);
        PerfReport report = service.generateReport("RPT-1", run.id(),
                "TPS 100；平均响应 50ms", "lisi");
        assertEquals(run.id(), report.runId());
    }
}
