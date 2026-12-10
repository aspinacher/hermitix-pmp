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
 * 功能用例领域（QA-01 切片；FR-M10「功能用例的登记、步骤设计、版本与评审，并接收统一执行回执」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>被引用用例禁删（{@link #deleteCase}——被计划/执行记录引用即拒）；</li>
 *   <li>历史版本可回溯（{@link #createVersion}/{@link #restoreVersion}：
 *       版本链 append-only＋恢复留痕，禁物理抹旧版）；</li>
 *   <li>执行记录反查版本（{@link #recordExecution} 记执行时版本号，
 *       {@link #executionsOf} 反查＝执行记录锚定当时版本）；</li>
 *   <li>步骤结构化（{@link CaseStep} seq 有序；用例步骤为有序列表）。</li>
 * </ul>
 */
public final class CaseService {
    /** 用例状态（原型 m10-01 状态列）。 */
    public enum CaseStatus {
        DRAFT("草稿"), REVIEWING("评审中"), APPROVED("已评审"), ARCHIVED("已归档");

        private final String label;

        CaseStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 执行结论（统一执行回执）。 */
    public enum ExecutionVerdict {
        PASSED("通过"), FAILED("失败"), BLOCKED("阻塞"), SKIPPED("跳过");

        private final String label;

        ExecutionVerdict(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 步骤（seq 结构化；步骤集有序）。 */
    public record CaseStep(int seq, String action, String expected) {
        public CaseStep {
            Objects.requireNonNull(action, "action");
            if (seq <= 0) {
                throw new IllegalArgumentException("步骤序号必须为正: " + seq);
            }
        }
    }

    /** 用例版本（版本链节点；内容快照＋说明）。 */
    public record CaseVersion(String caseCode, int version, String note,
            String author, Instant at, List<CaseStep> steps) {
        public CaseVersion {
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }

    /** 执行记录（锚定当时版本号——反查依据）。 */
    public record ExecutionRecord(String id, String caseCode, int caseVersion,
            ExecutionVerdict verdict, String executor, Instant at) {
    }

    /** 用例（当前版本指针＋引用集＋状态）。 */
    public record TestCase(String code, String title, String module, String projectCode,
            int currentVersion, CaseStatus status, Set<String> referencedBy) {
        public TestCase {
            referencedBy = referencedBy == null ? Set.of() : Set.copyOf(referencedBy);
        }

        public boolean isReferenced() {
            return !referencedBy.isEmpty();
        }
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, REFERENCED_CASE, ILLEGAL_TRANSITION,
            VERSION_NOT_FOUND, ILLEGAL_STATUS, PROJECT_REQUIRED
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
        List<TestCase> cases();

        Optional<TestCase> findCase(String code);

        void putCase(TestCase testCase);

        List<CaseVersion> versions(String caseCode);

        void putVersion(CaseVersion version);

        List<ExecutionRecord> executions(String caseCode);

        void putExecution(ExecutionRecord record);
    }

    private final Repository repository;
    private final Instant now;

    public CaseService(Repository repository) {
        this(repository, Instant.now());
    }

    public CaseService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /** 登记用例（默认 DRAFT；编号唯一）。 */
    public TestCase create(String code, String title, String module, String projectCode)
            throws RejectedException {
        if (projectCode == null || projectCode.isBlank()) {
            throw new RejectedException(RejectedException.Reason.PROJECT_REQUIRED);
        }
        if (repository.findCase(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        TestCase testCase = new TestCase(code, title, module, projectCode, 0, CaseStatus.DRAFT, Set.of());
        repository.putCase(testCase);
        return testCase;
    }

    /**
     * 建新版本（版本链 append-only；步骤为空即从当前版本继承）。
     *
     * <p>反例「历史版本可回溯」的写侧：旧版永不删（putVersion 只增），
     * 用例 currentVersion 前移；后续版本可经 {@link #diff} 对比、
     * {@link #restoreVersion} 回退（恢复即新版本＋留痕，禁倒洗版本号）。
     */
    public CaseVersion createVersion(String caseCode, String note, String author,
            List<CaseStep> steps) throws RejectedException {
        TestCase testCase = repository.findCase(caseCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        List<CaseStep> effective = steps == null || steps.isEmpty()
                ? currentSteps(caseCode)
                : List.copyOf(steps);
        int next = repository.versions(caseCode).stream()
                .mapToInt(CaseVersion::version).max().orElse(0) + 1;
        CaseVersion version = new CaseVersion(caseCode, next, note, author, now, effective);
        repository.putVersion(version);
        repository.putCase(new TestCase(testCase.code(), testCase.title(),
                testCase.module(), testCase.projectCode(), next, testCase.status(), testCase.referencedBy()));
        return version;
    }

    private List<CaseStep> currentSteps(String caseCode) {
        return repository.versions(caseCode).stream()
                .filter(v -> v.version() == versionOf(caseCode))
                .findFirst()
                .map(CaseVersion::steps)
                .orElse(List.of());
    }

    private int versionOf(String caseCode) {
        return repository.findCase(caseCode).map(TestCase::currentVersion).orElse(0);
    }

    /**
     * 版本差异（反例「历史版本可回溯」的读侧）。
     *
     * <p>返回两版的步骤集差异：added/removed（按 seq 对齐）；
     * 任一版本不存在即拒（NOT_FOUND 禁拿空集冒充无差异）。
     */
    public Map<String, List<CaseStep>> diff(String caseCode, int fromVersion,
            int toVersion) throws RejectedException {
        List<CaseStep> from = stepsOf(caseCode, fromVersion);
        List<CaseStep> to = stepsOf(caseCode, toVersion);
        Set<Integer> fromSeqs = new LinkedHashSet<>();
        for (CaseStep s : from) {
            fromSeqs.add(s.seq());
        }
        Set<Integer> toSeqs = new LinkedHashSet<>();
        for (CaseStep s : to) {
            toSeqs.add(s.seq());
        }
        List<CaseStep> added = new ArrayList<>();
        for (CaseStep s : to) {
            if (!fromSeqs.contains(s.seq())) {
                added.add(s);
            }
        }
        List<CaseStep> removed = new ArrayList<>();
        for (CaseStep s : from) {
            if (!toSeqs.contains(s.seq())) {
                removed.add(s);
            }
        }
        Map<String, List<CaseStep>> result = new LinkedHashMap<>();
        result.put("added", added);
        result.put("removed", removed);
        return result;
    }

    private List<CaseStep> stepsOf(String caseCode, int version)
            throws RejectedException {
        return repository.versions(caseCode).stream()
                .filter(v -> v.version() == version)
                .findFirst()
                .map(CaseVersion::steps)
                .orElseThrow(() -> new RejectedException(
                        RejectedException.Reason.VERSION_NOT_FOUND));
    }

    /**
     * 恢复版本（反例：恢复留痕——恢复＝以旧版内容建新版，版本号继续递增，
     * 禁倒回版本号（禁篡改历史链条））。
     */
    public CaseVersion restoreVersion(String caseCode, int targetVersion,
            String author) throws RejectedException {
        CaseVersion target = repository.versions(caseCode).stream()
                .filter(v -> v.version() == targetVersion)
                .findFirst()
                .orElseThrow(() -> new RejectedException(
                        RejectedException.Reason.VERSION_NOT_FOUND));
        return createVersion(caseCode, "恢复自 v" + targetVersion, author, target.steps());
    }

    /** 登记引用（计划/执行记录引用用例——禁删判据来源）。 */
    public void addReference(String caseCode, String referencer)
            throws RejectedException {
        TestCase testCase = repository.findCase(caseCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Set<String> refs = new LinkedHashSet<>(testCase.referencedBy());
        refs.add(referencer);
        repository.putCase(new TestCase(testCase.code(), testCase.title(),
                testCase.module(), testCase.projectCode(), testCase.currentVersion(), testCase.status(), refs));
    }

    /**
     * 删除用例（反例：被引用用例禁删）。
     *
     * <p>引用集非空即拒；未引用删除＝归档（留档可追，禁物理抹除）。
     */
    public void deleteCase(String caseCode) throws RejectedException {
        TestCase testCase = repository.findCase(caseCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (testCase.isReferenced()) {
            throw new RejectedException(RejectedException.Reason.REFERENCED_CASE);
        }
        repository.putCase(new TestCase(testCase.code(), testCase.title(),
                testCase.module(), testCase.projectCode(), testCase.currentVersion(), CaseStatus.ARCHIVED,
                Set.of()));
    }

    /**
     * 记录执行回执（反例：执行记录反查版本）。
     *
     * <p>回执锚定**当时**用例版本号（currentVersion 快照）——
     * 后续版本演进不回改历史回执，反查即知当时执行的是哪版。
     *
     * <p>执行即引用：回执写入同时把执行 id 登记进用例引用集（FR-M10「被引用用例禁删」
     * 的引用源含执行记录——漏此链会让「被执行的用例仍可删」，属真实缺陷）。
     */
    public ExecutionRecord recordExecution(String id, String caseCode,
            ExecutionVerdict verdict, String executor) throws RejectedException {
        TestCase testCase = repository.findCase(caseCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        ExecutionRecord record = new ExecutionRecord(id, caseCode,
                testCase.currentVersion(), verdict, executor, now);
        repository.putExecution(record);
        // 执行即引用：回执＝引用源（禁删判据）
        Set<String> refs = new LinkedHashSet<>(testCase.referencedBy());
        refs.add(id);
        repository.putCase(new TestCase(testCase.code(), testCase.title(),
                testCase.module(), testCase.projectCode(), testCase.currentVersion(), testCase.status(), refs));
        return record;
    }

    /** 执行记录列表（反查入口）。 */
    public List<ExecutionRecord> executionsOf(String caseCode) {
        return List.copyOf(repository.executions(caseCode));
    }

    /** 用例列表。 */
    public List<TestCase> cases() {
        return List.copyOf(repository.cases());
    }

    /** 版本链列表（只读直出；append-only 可回溯）。 */
    public List<CaseVersion> versions(String caseCode) {
        return List.copyOf(repository.versions(caseCode));
    }
}
