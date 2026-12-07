package cn.hermitix.pmp.testing;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 性能场景领域（QA-06 切片；FR-M13「性能目标、脚本、场景编排、执行监控、历史与报告」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>校验失败脚本禁生效（{@link #saveScript} 校验器注入，校验失败→DRAFT 不生效——
       SCRIPT_VALIDATION_FAILED）；</li>
 *   <li>编排可重复触发（{@link #runScenario} 同编排多次执行产生多条执行记录，
       禁「已执行」状态挡重复触发）；</li>
 *   <li>监控与执行记录一致（{@link #recordMonitor} 监控样本必须锚定存在的执行 ID——
       MONITOR_ORPHAN 拒孤样本）；</li>
 *   <li>报告只能由真实执行记录生成（{@link #generateReport} 无执行记录拒——
       REPORT_WITHOUT_EXECUTION；报告锚定执行 ID 快照）。</li>
 * </ul>
 */
public final class PerformanceService {
    /** 脚本状态（校验失败不生效）。 */
    public enum ScriptStatus {
        DRAFT("草稿（未生效）"), EFFECTIVE("已生效");

        private final String label;

        ScriptStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 性能脚本（DSL＋校验器结果决定是否生效）。 */
    public record PerfScript(String code, String name, String dsl, ScriptStatus status,
            String validationError, String author, Instant at) {
    }

    /** 场景编排（脚本×线程组；可重复触发）。 */
    public record Scenario(String code, String name, String scriptCode,
            int threadCount, int durationSeconds) {
    }

    /** 场景执行记录（一次触发一条）。 */
    public record ScenarioRun(String id, String scenarioCode, Instant startedAt,
            Instant finishedAt, String trigger) {
    }

    /** 监控样本（锚定执行 ID）。 */
    public record MonitorSample(String id, String runId, long tps,
            long avgResponseMs, long errorCount, Instant at) {
    }

    /** 报告（锚定执行 ID 快照）。 */
    public record PerfReport(String code, String runId, String summary,
            Instant generatedAt, String operator) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, SCRIPT_VALIDATION_FAILED, SCRIPT_NOT_EFFECTIVE,
            RUN_NOT_FINISHED, MONITOR_ORPHAN, REPORT_WITHOUT_EXECUTION
        }

        private final Reason reason;
        private final String detail;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
            this.detail = null;
        }

        public RejectedException(Reason reason, String detail) {
            super(detail == null ? reason.name() : reason.name() + ": " + detail);
            this.reason = reason;
            this.detail = detail;
        }

        public Reason reason() {
            return reason;
        }

        public String detail() {
            return detail;
        }
    }

    /** 存储端口。 */
    public interface Repository {
        Optional<PerfScript> findScript(String code);

        void putScript(PerfScript script);

        Optional<Scenario> findScenario(String code);

        void putScenario(Scenario scenario);

        List<ScenarioRun> runs(String scenarioCode);

        void putRun(ScenarioRun run);

        List<MonitorSample> samples(String runId);

        void putSample(MonitorSample sample);

        List<PerfReport> reports(String runId);

        void putReport(PerfReport report);
    }

    private final Repository repository;
    private final Instant now;

    public PerformanceService(Repository repository) {
        this(repository, Instant.now());
    }

    public PerformanceService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /**
     * 保存脚本（反例：校验失败禁生效——validator 注入，失败→DRAFT 不生效）。
     */
    public PerfScript saveScript(String code, String name, String dsl, String author,
            java.util.function.Predicate<String> validator) throws RejectedException {
        boolean valid = validator.test(dsl);
        PerfScript script = new PerfScript(code, name, dsl,
                valid ? ScriptStatus.EFFECTIVE : ScriptStatus.DRAFT,
                valid ? null : "DSL 校验失败", author, now);
        repository.putScript(script);
        if (!valid) {
            throw new RejectedException(RejectedException.Reason.SCRIPT_VALIDATION_FAILED,
                    "DSL 校验失败，脚本未生效（状态＝草稿）");
        }
        return script;
    }

    /** 创建场景编排（引用已生效脚本）。 */
    public Scenario createScenario(String code, String name, String scriptCode,
            int threadCount, int durationSeconds) throws RejectedException {
        PerfScript script = repository.findScript(scriptCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (script.status() != ScriptStatus.EFFECTIVE) {
            throw new RejectedException(RejectedException.Reason.SCRIPT_NOT_EFFECTIVE,
                    "脚本未生效（校验失败），禁止编排");
        }
        if (repository.findScenario(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Scenario scenario = new Scenario(code, name, scriptCode, threadCount,
                durationSeconds);
        repository.putScenario(scenario);
        return scenario;
    }

    /**
     * 触发场景执行（反例：可重复触发——同编排多次执行产生多条记录，禁状态挡）。
     */
    public ScenarioRun run(String scenarioCode, String trigger)
            throws RejectedException {
        repository.findScenario(scenarioCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        int seq = repository.runs(scenarioCode).size() + 1;
        ScenarioRun run = new ScenarioRun(scenarioCode + "/run-" + seq, scenarioCode,
                now, now, trigger);
        repository.putRun(run);
        return run;
    }

    /**
     * 记录监控样本（反例：监控与执行记录一致——孤样本拒）。
     */
    public MonitorSample recordMonitor(String id, String runId, long tps,
            long avgResponseMs, long errorCount) throws RejectedException {
        boolean runExists = repository.runs(runOf(runId)).stream()
                .anyMatch(r -> r.id().equals(runId));
        if (!runExists) {
            throw new RejectedException(RejectedException.Reason.MONITOR_ORPHAN,
                    "监控样本锚定的执行不存在");
        }
        MonitorSample sample = new MonitorSample(id, runId, tps, avgResponseMs,
                errorCount, now);
        repository.putSample(sample);
        return sample;
    }

    private String runOf(String runId) {
        int idx = runId.lastIndexOf("/");
        return idx > 0 ? runId.substring(0, idx) : runId;
    }

    /**
     * 生成报告（反例：报告只能由真实执行记录生成——无执行记录拒）。
     */
    public PerfReport generateReport(String code, String runId, String summary,
            String operator) throws RejectedException {
        boolean runExists = repository.runs(runOf(runId)).stream()
                .anyMatch(r -> r.id().equals(runId));
        if (!runExists) {
            throw new RejectedException(RejectedException.Reason.REPORT_WITHOUT_EXECUTION,
                    "报告锚定的执行不存在，禁凭空生成");
        }
        PerfReport report = new PerfReport(code, runId, summary, now, operator);
        repository.putReport(report);
        return report;
    }

    /** 执行记录列表（历史与报告的来源）。 */
    public List<ScenarioRun> runs(String scenarioCode) {
        return List.copyOf(repository.runs(scenarioCode));
    }

    /** 监控样本列表（监控与执行一致的反查）。 */
    public List<MonitorSample> samples(String runId) {
        return List.copyOf(repository.samples(runId));
    }
}
