package cn.hermitix.pmp.testing;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 测试计划领域（QA-04 切片；FR-M09「测试计划并关联用例和执行记录，按同一口径汇总进度」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>非法跃迁拒绝（{@link #TRANSITIONS}：草稿→激活→归档 单向链，激活/归档零出边）；</li>
 *   <li>草稿态禁挂用例（激活后才可挂——PLAN_NOT_ACTIVATED，同 M06 立项单口径）；</li>
 *   <li>进度与实际记录一致（{@link #progress} 按**执行回执实算**，禁手工填进度）；</li>
 *   <li>无执行证据不得显示已完成（{@link #complete} 无回执或未全执行拒——
       NO_EVIDENCE_FOR_COMPLETE）；</li>
 *   <li>执行回执统一入口（{@link #recordExecution} 复用 QA-01 的锚定版本口径）。</li>
 * </ul>
 */
public final class TestPlanService {
    /** 计划状态（原型 m09-01 状态机）。 */
    public enum PlanStatus {
        DRAFT("草稿"), ACTIVE("激活"), ARCHIVED("归档");

        private final String label;

        PlanStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 测试计划（编号/名称/负责人/状态）。 */
    public record TestPlan(String code, String name, String owner, String projectCode, PlanStatus status,
            Set<String> caseCodes, Instant activatedAt) {
        public TestPlan {
            caseCodes = caseCodes == null ? Set.of() : Set.copyOf(caseCodes);
        }
    }

    /** 计划执行记录（锚定计划＋用例＋结论；统一回执入口）。 */
    public record PlanExecution(String id, String planCode, String caseCode,
            CaseService.ExecutionVerdict verdict, String executor, Instant at) {
    }

    /** 进度（同一口径汇总：按执行回执实算，禁手工填）。 */
    public record PlanProgress(int totalCases, int executedCases, int passed,
            int failed, boolean allExecuted) {
    }

    /** 状态机合法边（草稿→激活→归档 单向链；激活/归档零出边）。 */
    private static final Map<PlanStatus, Set<PlanStatus>> TRANSITIONS = Map.of(
            PlanStatus.DRAFT, Set.of(PlanStatus.ACTIVE),
            PlanStatus.ACTIVE, Set.of(PlanStatus.ARCHIVED),
            PlanStatus.ARCHIVED, Set.of());

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, ILLEGAL_TRANSITION, PLAN_NOT_ACTIVATED,
            NO_EVIDENCE_FOR_COMPLETE, CASE_NOT_IN_PLAN, PROJECT_REQUIRED
        }

        private final Reason reason;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    /** 存储端口。 */
    public interface Repository {
        List<TestPlan> plans();

        Optional<TestPlan> findPlan(String code);

        void putPlan(TestPlan plan);

        List<PlanExecution> executions(String planCode);

        void putExecution(PlanExecution record);
    }

    private final Repository repository;
    private final Instant now;

    public TestPlanService(Repository repository) {
        this(repository, Instant.now());
    }

    public TestPlanService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /** 创建计划（草稿态；编号唯一）。 */
    public TestPlan create(String code, String name, String owner, String projectCode)
            throws RejectedException {
        if (projectCode == null || projectCode.isBlank()) {
            throw new RejectedException(RejectedException.Reason.PROJECT_REQUIRED);
        }
        if (repository.findPlan(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        TestPlan plan = new TestPlan(code, name, owner, projectCode, PlanStatus.DRAFT, Set.of(), null);
        repository.putPlan(plan);
        return plan;
    }

    /** 流转（反例：非法跃迁拒绝；合法边见 TRANSITIONS）。 */
    public TestPlan transition(String code, PlanStatus target)
            throws RejectedException {
        TestPlan current = repository.findPlan(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Set<PlanStatus> allowed = TRANSITIONS.getOrDefault(current.status(), Set.of());
        if (!allowed.contains(target)) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        TestPlan next = new TestPlan(current.code(), current.name(), current.owner(), current.projectCode(),
                target, current.caseCodes(),
                target == PlanStatus.ACTIVE ? now : current.activatedAt());
        repository.putPlan(next);
        return next;
    }

    /**
     * 挂用例（反例：草稿态禁挂——激活后才可挂，同 M06 立项单口径）。
     */
    public TestPlan attachCase(String planCode, String caseCode)
            throws RejectedException {
        TestPlan current = repository.findPlan(planCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (current.status() != PlanStatus.ACTIVE) {
            throw new RejectedException(RejectedException.Reason.PLAN_NOT_ACTIVATED);
        }
        Set<String> next = new LinkedHashSet<>(current.caseCodes());
        next.add(caseCode);
        TestPlan updated = new TestPlan(current.code(), current.name(), current.owner(), current.projectCode(),
                current.status(), next, current.activatedAt());
        repository.putPlan(updated);
        return updated;
    }

    /**
     * 记录执行回执（统一入口；反例：执行的用例必须在计划范围内——CASE_NOT_IN_PLAN，
     * 禁计划外执行混入进度）。
     */
    public PlanExecution recordExecution(String id, String planCode, String caseCode,
            CaseService.ExecutionVerdict verdict, String executor) throws RejectedException {
        TestPlan plan = repository.findPlan(planCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (plan.status() != PlanStatus.ACTIVE) {
            throw new RejectedException(RejectedException.Reason.PLAN_NOT_ACTIVATED);
        }
        if (!plan.caseCodes().contains(caseCode)) {
            throw new RejectedException(RejectedException.Reason.CASE_NOT_IN_PLAN);
        }
        PlanExecution record = new PlanExecution(id, planCode, caseCode, verdict,
                executor, now);
        repository.putExecution(record);
        return record;
    }

    /**
     * 进度（FR-M09「进度与实际记录一致」：按执行回执实算，禁手工填进度）。
     */
    public PlanProgress progress(String planCode) throws RejectedException {
        TestPlan plan = repository.findPlan(planCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        List<PlanExecution> records = repository.executions(planCode);
        Set<String> executedCases = new LinkedHashSet<>();
        int passed = 0;
        int failed = 0;
        for (PlanExecution r : records) {
            executedCases.add(r.caseCode());
            if (r.verdict() == CaseService.ExecutionVerdict.PASSED) {
                passed++;
            } else if (r.verdict() == CaseService.ExecutionVerdict.FAILED) {
                failed++;
            }
        }
        return new PlanProgress(plan.caseCodes().size(), executedCases.size(), passed,
                failed, executedCases.containsAll(plan.caseCodes())
                        && !plan.caseCodes().isEmpty());
    }

    /**
     * 完成计划（反例：无执行证据不得显示已完成）。
     *
     * <p>闸门：①全部挂载用例有执行回执（NO_EVIDENCE_FOR_COMPLETE）；
     * ②激活态才可完成（归档/草稿拒）。
     */
    public TestPlan complete(String code) throws RejectedException {
        TestPlan plan = repository.findPlan(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (plan.status() != PlanStatus.ACTIVE) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        PlanProgress progress = progress(code);
        if (progress.totalCases() == 0 || !progress.allExecuted()) {
            // 无执行证据不得显示已完成
            throw new RejectedException(RejectedException.Reason.NO_EVIDENCE_FOR_COMPLETE);
        }
        TestPlan next = new TestPlan(plan.code(), plan.name(), plan.owner(), plan.projectCode(),
                PlanStatus.ARCHIVED, plan.caseCodes(), plan.activatedAt());
        repository.putPlan(next);
        return next;
    }

    /** 计划列表。 */
    public List<TestPlan> plans() {
        return List.copyOf(repository.plans());
    }

    /** 执行记录列表（原型 m09-02 执行跟踪）。 */
    public List<PlanExecution> executions(String planCode) {
        return List.copyOf(repository.executions(planCode));
    }
}
