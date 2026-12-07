package cn.hermitix.pmp.testing;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 混沌工程领域（QA-24 切片；FR-M20「混沌场景、演练目标与故障模板；每个场景声明稳态指标
 * 与验证假设，经节点契约执行故障注入，并控制爆炸半径、支持中止回滚与演练记录」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>不存在故障模板拒绝（{@link #createScenario}：TEMPLATE_NOT_FOUND——模板白名单）；</li>
 *   <li>稳态指标与验证假设未声明拒绝执行（{@link #start}：未声明拒——
       HYPOTHESIS_REQUIRED，执行前置闸门）；</li>
 *   <li>爆炸半径与中止条件可配置（{@link Scenario}：radius/nodes＋abortCondition 字段）；</li>
 *   <li>演练可中止回滚（{@link #abort}：RUNNING→ABORTED 留回滚记录）；</li>
 *   <li>注入执行与结果留痕（{@link RunRecord} 锚定场景＋节点契约＋结果——append-only）。</li>
 * </ul>
 */
public final class ChaosService {
    /** 故障模板（白名单）。 */
    public enum FaultTemplate {
        CPU_STRESS("CPU 压力"), LATENCY_INJECT("延迟注入"), PACKET_LOSS("丢包"),
        KILL_PROCESS("进程终止"), DISK_FILL("磁盘填满");

        private final String label;

        FaultTemplate(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 混沌场景（模板＋稳态指标＋验证假设＋爆炸半径＋中止条件）。 */
    public record Scenario(String code, String name, String faultTemplate,
            String steadyStateMetric, String hypothesis, List<String> targetNodes,
            String abortCondition, String author, Instant at) {
    }

    /** 演练记录（状态机 RUNNING→COMPLETED/ABORTED；注入执行与结果留痕）。 */
    public record RunRecord(String id, String scenarioCode, String state,
            String injectionResult, String rollbackNote, Instant at) {
    }

    /** 拒绝（反例消息统一；detail 三件套一次写齐）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, TEMPLATE_NOT_FOUND, HYPOTHESIS_REQUIRED,
            ILLEGAL_TRANSITION, NODE_NOT_IN_RADIUS
        }

        private final Reason reason;
        private final String detail;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
            this.detail = null;
        }

        public RejectedException(Reason reason, String detail) {
            super(detail == null ? reason.name() : detail);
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
        Optional<Scenario> findScenario(String code);

        void putScenario(Scenario scenario);

        List<RunRecord> runs(String scenarioCode);

        void putRun(RunRecord run);
    }

    private final Repository repository;
    private final Instant now;

    public ChaosService(Repository repository) {
        this(repository, Instant.now());
    }

    public ChaosService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /**
     * 创建混沌场景（反例：不存在故障模板拒绝——TEMPLATE_NOT_FOUND 白名单校验）。
     */
    public Scenario createScenario(String code, String name, String faultTemplate,
            String steadyStateMetric, String hypothesis, List<String> targetNodes,
            String abortCondition, String author) throws RejectedException {
        try {
            FaultTemplate.valueOf(faultTemplate);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new RejectedException(RejectedException.Reason.TEMPLATE_NOT_FOUND,
                    "不存在故障模板: " + faultTemplate);
        }
        if (repository.findScenario(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Scenario scenario = new Scenario(code, name, faultTemplate, steadyStateMetric,
                hypothesis, targetNodes == null ? List.of() : List.copyOf(targetNodes),
                abortCondition, author, now);
        repository.putScenario(scenario);
        return scenario;
    }

    /**
     * 开始演练（反例：稳态指标与验证假设未声明拒绝执行——HYPOTHESIS_REQUIRED 前置闸门；
       注入节点必须在爆炸半径内——NODE_NOT_IN_RADIUS）。
     */
    public RunRecord start(String runId, String scenarioCode, String injectionNode)
            throws RejectedException {
        Scenario scenario = repository.findScenario(scenarioCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (scenario.steadyStateMetric() == null || scenario.steadyStateMetric().isBlank()
                || scenario.hypothesis() == null || scenario.hypothesis().isBlank()) {
            throw new RejectedException(RejectedException.Reason.HYPOTHESIS_REQUIRED,
                    "稳态指标与验证假设未声明，拒绝执行");
        }
        if (!scenario.targetNodes().contains(injectionNode)) {
            throw new RejectedException(RejectedException.Reason.NODE_NOT_IN_RADIUS,
                    "注入节点超出爆炸半径");
        }
        RunRecord run = new RunRecord(runId, scenarioCode, "RUNNING",
                scenario.faultTemplate() + " 注入 " + injectionNode, null, now);
        repository.putRun(run);
        return run;
    }

    /**
     * 演练完成（RUNNING→COMPLETED；结果留痕）。
     */
    public RunRecord complete(String runId, String injectionResult) throws RejectedException {
        RunRecord current = latestRun(runId);
        if (!current.state().equals("RUNNING")) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        RunRecord done = new RunRecord(current.id(), current.scenarioCode(), "COMPLETED",
                injectionResult, null, now);
        repository.putRun(done);
        return done;
    }

    /**
     * 演练中止回滚（RUNNING→ABORTED；回滚说明留痕）。
     */
    public RunRecord abort(String runId, String rollbackNote) throws RejectedException {
        RunRecord current = latestRun(runId);
        if (!current.state().equals("RUNNING")) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        RunRecord aborted = new RunRecord(current.id(), current.scenarioCode(), "ABORTED",
                current.injectionResult(), rollbackNote, now);
        repository.putRun(aborted);
        return aborted;
    }

    private RunRecord latestRun(String runId) throws RejectedException {
        List<RunRecord> history = repository.runs(runId.split("/")[0]);
        return history.stream().filter(r -> r.id().equals(runId))
                .reduce((first, second) -> second)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
    }

    /** 演练历史（留痕查询）。 */
    public List<RunRecord> runs(String scenarioCode) {
        return List.copyOf(repository.runs(scenarioCode));
    }
}
