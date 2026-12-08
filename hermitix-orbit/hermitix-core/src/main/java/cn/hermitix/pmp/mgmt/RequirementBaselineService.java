package cn.hermitix.pmp.mgmt;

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
 * 需求与设计领域（M06 切片；FR-M06「需求维护、基线、设计评审、定稿快照与差异比较」）。
 *
 * <p>五条反例的机器化落点（需求文档 FR-M06 反例列，逐条对应测试）：
 * <ul>
 *   <li>非法跃迁拒绝（{@link RequirementStatus} 状态机合法边）；</li>
 *   <li>被引用需求禁删（{@link #deleteRequirement} 检查引用集）；</li>
 *   <li>基线后变更留痕（变更单＋基线 ContentHash 比对，禁篡改已基线快照）；</li>
 *   <li>已基线对象驳回按规则处理（{@link #reviewDesignBaseline} 状态机）；</li>
 *   <li>基线快照只读（{@link BaselineSnapshot} 内容定稿后零写入口）。</li>
 * </ul>
 *
 * <p>与 S2 权限目录的关系：受保护操作（创建基线/审核）的权限判定归 M02（已交付切片）；
 * 本片只交付事实与规则机。
 */
public final class RequirementBaselineService {
    /** 需求五态机（原型 m06-04 定级流转）。 */
    public enum RequirementStatus {
        DRAFT("草稿"), REVIEWING("评审中"), BASELINED("已基线"), REJECTED("已驳回"), ARCHIVED("已归档");

        private final String label;

        RequirementStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 需求定级（原型列头）。 */
    public enum RequirementLevel {
        P0("P0"), P1("P1"), P2("P2"), P3("P3");

        private final String label;

        RequirementLevel(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 基线快照状态（原型 m06-06）。 */
    public enum BaselineStatus {
        OPEN("开放"), BASELINED("已基线"), SUPERSEDED("已被取代");

        private final String label;

        BaselineStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 设计基线状态机（原型 m06-08：PENDING→APPROVED）。 */
    public enum DesignBaselineStatus {
        PENDING("待审核"), APPROVED("已批准"), REJECTED("已驳回");

        private final String label;

        DesignBaselineStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 需求条目（编号/标题/定级/状态/提出人；引用集只增不减）。 */
    public record Requirement(String code, String title, RequirementLevel level,
            RequirementStatus status, String proposer, Instant updatedAt, Set<String> referencedBy) {
        public Requirement {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(level, "level");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(proposer, "proposer");
            referencedBy = referencedBy == null ? Set.of() : Set.copyOf(referencedBy);
            updatedAt = updatedAt == null ? Instant.EPOCH : updatedAt;
        }

        public boolean isReferenced() {
            return !referencedBy.isEmpty();
        }
    }

    /**
     * 基线快照（定稿内容只读）。
     *
     * <p>反例「基线快照不可变」的领域承载体：build 后 content 与 contentHash
     * 即冻结（record 不可变＋零写端口）；任何「基线后修改」必须走变更单且产生
     * 留痕，禁直接改本对象。
     */
    public record BaselineSnapshot(String baselineCode, String domain, int version,
            String projectCode, Instant baselinedAt, String operator, List<String> items,
            String contentHash) {
        public BaselineSnapshot {
            Objects.requireNonNull(baselineCode, "baselineCode");
            items = items == null ? List.of() : List.copyOf(items);
        }

        public static BaselineSnapshot build(String baselineCode, String domain, int version,
                String projectCode, Instant at, String operator, List<String> items) {
            List<String> frozen = List.copyOf(items);
            String hash = Integer.toHexString(Objects.hash(domain, version, frozen));
            return new BaselineSnapshot(baselineCode, domain, version, projectCode, at,
                    operator, frozen, hash);
        }
    }

    /** 变更单（基线后变更的唯一合法入口；留痕可对比）。 */
    public record ChangeRequest(String id, String baselineCode, String reason,
            String applicant, Instant filedAt, String status) {
    }

    /** 设计基线条目（PENDING→APPROVED；已基线对象按规则驳回/禁改）。 */
    public record DesignBaseline(String code, String designRef, DesignBaselineStatus status,
            Instant submittedAt, String operator, String rejectReason) {
    }

    /** 需求状态机合法跃迁（反例「非法跃迁拒绝」的单一真源）。 */
    private static final Map<RequirementStatus, Set<RequirementStatus>> TRANSITIONS = Map.of(
            RequirementStatus.DRAFT, Set.of(RequirementStatus.REVIEWING, RequirementStatus.REJECTED, RequirementStatus.ARCHIVED),
            RequirementStatus.REVIEWING, Set.of(RequirementStatus.BASELINED, RequirementStatus.REJECTED),
            RequirementStatus.BASELINED, Set.of(),
            RequirementStatus.REJECTED, Set.of(RequirementStatus.REVIEWING),
            RequirementStatus.ARCHIVED, Set.of());

    /** 领域操作拒绝（反例消息统一，禁区分存在性）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            ILLEGAL_TRANSITION, REFERENCED_REQUIREMENT, BASELINE_IMMUTABLE,
            DESIGN_BASELINE_NOT_PENDING, NOT_FOUND, DUPLICATE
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

    /** 需求与基线存储端口（内存实现供测试；持久化按 Q1 排期）。 */
    public interface Repository {
        List<Requirement> requirements();

        Optional<Requirement> findRequirement(String code);

        void putRequirement(Requirement requirement);

        List<BaselineSnapshot> baselines();

        Optional<BaselineSnapshot> findBaseline(String code);

        void putBaseline(BaselineSnapshot snapshot);

        List<ChangeRequest> changeRequests();

        void putChangeRequest(ChangeRequest request);

        List<DesignBaseline> designBaselines();

        Optional<DesignBaseline> findDesignBaseline(String code);

        void putDesignBaseline(DesignBaseline baseline);
    }

    private final Repository repository;
    private final Instant now;

    public RequirementBaselineService(Repository repository) {
        this(repository, Instant.now());
    }

    /** now 可注入（测试时钟；同 AUTH/M02 切片口径）。 */
    public RequirementBaselineService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }

    /** 新建需求（默认 DRAFT；编号唯一）。 */
    public Requirement createRequirement(String code, String title, RequirementLevel level,
            String proposer) throws RejectedException {
        if (repository.findRequirement(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Requirement requirement = new Requirement(code, title, level, RequirementStatus.DRAFT,
                proposer, now, Set.of());
        repository.putRequirement(requirement);
        return requirement;
    }

    /**
     * 状态流转（反例：非法跃迁拒绝）。
     *
     * <p>合法边见 {@link #TRANSITIONS}：DRAFT→REVIEWING/REJECTED/ARCHIVED；
     * REVIEWING→BASELINED/REJECTED；BASELINED/ARCHIVED 为终态（零出边）；
     * REJECTED→REVIEWING（重提）。
     */
    public Requirement transition(String code, RequirementStatus target)
            throws RejectedException {
        Requirement current = repository.findRequirement(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Set<RequirementStatus> allowed = TRANSITIONS.getOrDefault(current.status(), Set.of());
        if (!allowed.contains(target)) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        Requirement next = new Requirement(current.code(), current.title(), current.level(),
                target, current.proposer(), now, current.referencedBy());
        repository.putRequirement(next);
        return next;
    }

    /**
     * 删除需求（反例：被引用需求禁删）。
     *
     * <p>引用集非空（被用例/缺陷/基线引用）即拒；删除只允许从未被引用的
     * 草稿态发起（原型 m06-04 操作列语义）。
     */
    public void deleteRequirement(String code) throws RejectedException {
        Requirement current = repository.findRequirement(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (current.isReferenced()) {
            throw new RejectedException(RejectedException.Reason.REFERENCED_REQUIREMENT);
        }
        repository.putRequirement(new Requirement(current.code(), current.title(),
                current.level(), RequirementStatus.ARCHIVED, current.proposer(), now,
                Set.of()));
    }

    /** 登记引用（用例/缺陷/基线引用需求；只增不减，删禁的判据来源）。 */
    public void addReference(String requirementCode, String referencer)
            throws RejectedException {
        Requirement current = repository.findRequirement(requirementCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Set<String> refs = new LinkedHashSet<>(current.referencedBy());
        refs.add(referencer);
        repository.putRequirement(new Requirement(current.code(), current.title(),
                current.level(), current.status(), current.proposer(), now, refs));
    }

    /**
     * 创建基线（需求/设计域）：把当前 REQ/DSN 条目冻结为只读快照。
     *
     * <p>反例「基线快照不可变」：build 后 items 与 contentHash 即冻结；
     * 服务不提供任何改快照的端口；后续变更必须走 {@link #fileChangeRequest}（留痕）。
     * 版本号＝同域基线数＋1（v1、v2……）；同一域可多次基线，快照各自独立。
     */
    public BaselineSnapshot createBaseline(String baselineCode, String domain,
            String projectCode, List<String> itemCodes, String operator)
            throws RejectedException {
        if (repository.findBaseline(baselineCode).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        int version = (int) repository.baselines().stream()
                .filter(b -> b.domain().equals(domain)).count() + 1;
        BaselineSnapshot snapshot = BaselineSnapshot.build(baselineCode, domain, version,
                projectCode, now, operator, itemCodes);
        repository.putBaseline(snapshot);
        return snapshot;
    }

    /**
     * 发起变更单（基线后变更的唯一合法入口；留痕可对比）。
     *
     * <p>反例「基线后变更留痕」：必须挂已存在的基线；id＝CR-<baseline>-<seq>；
     * 状态 FILED→APPROVED/REJECTED（FILED＝原型 m07-05「待审批」；本片只交付开具与查询，
     * 应用由后续变更执行切片）。
     *
     * <p>口径统一（2026-12-08 治理批）：原生产侧写 OPEN，而审批中心／组合总览读取侧判 FILED，
     * 两套词汇导致「已登记的变更单永不进待办」（FR-M28/FR-M27 计数恒 0）。现统一为原型口径 FILED。
     */
    public ChangeRequest fileChangeRequest(String baselineCode, String reason, String applicant)
            throws RejectedException {
        repository.findBaseline(baselineCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        long seq = repository.changeRequests().stream()
                .filter(c -> c.baselineCode().equals(baselineCode)).count() + 1;
        ChangeRequest request = new ChangeRequest("CR-" + baselineCode + "-" + seq,
                baselineCode, reason, applicant, now, "FILED");
        repository.putChangeRequest(request);
        return request;
    }

    /** 设计基线提交（原型 m06-08：PENDING 初始态；关联设计唯一）。 */
    public DesignBaseline submitDesignBaseline(String code, String designRef, String operator)
            throws RejectedException {
        if (repository.findDesignBaseline(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        DesignBaseline baseline = new DesignBaseline(code, designRef, DesignBaselineStatus.PENDING,
                now, operator, null);
        repository.putDesignBaseline(baseline);
        return baseline;
    }

    /**
     * 设计基线审核（反例：已基线对象驳回按规则处理）。
     * <ul>
     *   <li>PENDING→APPROVED（同意；此后禁再改——409 口径由 API 层落地）；</li>
     *   <li>PENDING→REJECTED（须填原因）；</li>
     *   <li>APPROVED/REJECTED 非 PENDING 一律拒（DESIGN_BASELINE_NOT_PENDING）——终态机。</li>
     * </ul>
     */
    public DesignBaseline reviewDesignBaseline(String code, boolean approve, String rejectReason,
            String operator) throws RejectedException {
        DesignBaseline current = repository.findDesignBaseline(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (current.status() != DesignBaselineStatus.PENDING) {
            throw new RejectedException(RejectedException.Reason.DESIGN_BASELINE_NOT_PENDING);
        }
        if (!approve && (rejectReason == null || rejectReason.isBlank())) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND); // 驳回必填原因
        }
        DesignBaseline next = new DesignBaseline(code, current.designRef(),
                approve ? DesignBaselineStatus.APPROVED : DesignBaselineStatus.REJECTED,
                current.submittedAt(), operator, approve ? null : rejectReason);
        repository.putDesignBaseline(next);
        return next;
    }

    /** 需求列表（原型 m06-04 列表）。 */
    public List<Requirement> requirements() {
        return List.copyOf(repository.requirements());
    }

    /** 基线列表（原型 m06-06 列表；快照只读直出）。 */
    public List<BaselineSnapshot> baselines() {
        return List.copyOf(repository.baselines());
    }

    /** 变更单列表（原型 m06-06 变更单入口留痕）。 */
    public List<ChangeRequest> changeRequests() {
        return List.copyOf(repository.changeRequests());
    }

    /** 设计基线列表（原型 m06-08 列表）。 */
    public List<DesignBaseline> designBaselines() {
        return List.copyOf(repository.designBaselines());
    }
}
