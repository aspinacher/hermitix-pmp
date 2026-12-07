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
 * 立项领域（M06 切片上半：FR-M06「立项状态机」＋里程碑＋干系人）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>非法跃迁拒绝（{@link #TRANSITIONS} 合法边表：DRAFT→ACTIVATED 单向，
       ACTIVATED/CLOSED 终态零出边——禁从激活态回退草稿）；</li>
 *   <li>草稿态禁挂需求（激活后才可挂——{@link #attachRequirement}）；</li>
 *   <li>干系人被引用（通知/验收）时禁删（{@link #removeStakeholder}，
       同 M06 被引用禁删口径）；</li>
 *   <li>里程碑金额非负＋日期非空（最小集校验，{@link #createMilestone}）。</li>
 * </ul>
 */
public final class CharterService {
    /** 立项单状态（原型 m06-01 状态机）。 */
    public enum CharterStatus {
        DRAFT("草稿"), ACTIVATED("已激活"), CLOSED("已关闭");

        private final String label;

        CharterStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 干系人影响度（原型 m06-03 列头）。 */
    public enum Influence {
        HIGH("高"), MEDIUM("中"), LOW("低");

        private final String label;

        Influence(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 立项单（编号/名称/负责人/状态/激活时刻）。 */
    public record Charter(String code, String name, String owner,
            CharterStatus status, Instant activatedAt) {
        public Charter {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(status, "status");
        }
    }

    /** 里程碑（金额/日期最小集；金额非负、日期非空）。 */
    public record Milestone(String code, String charterCode, String name,
            java.math.BigDecimal amount, Instant dueDate) {
        public Milestone {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(charterCode, "charterCode");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(dueDate, "dueDate");
            if (amount.signum() < 0) {
                throw new IllegalArgumentException("里程碑金额不能为负: " + amount);
            }
        }
    }

    /** 干系人（引用集只增不减——被通知/验收引用即禁删）。 */
    public record Stakeholder(String id, String charterCode, String name,
            String role, Influence influence, String channel,
            boolean notifyEnabled, Set<String> referencedBy) {
        public Stakeholder {
            referencedBy = referencedBy == null ? Set.of() : Set.copyOf(referencedBy);
        }

        public boolean isReferenced() {
            return !referencedBy.isEmpty();
        }
    }

    /** 立项单状态机合法跃迁（反例：非法跃迁拒绝的单一真源）。 */
    private static final Map<CharterStatus, Set<CharterStatus>> TRANSITIONS = Map.of(
            CharterStatus.DRAFT, Set.of(CharterStatus.ACTIVATED),
            CharterStatus.ACTIVATED, Set.of(CharterStatus.CLOSED),
            CharterStatus.CLOSED, Set.of());

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            ILLEGAL_TRANSITION, NOT_FOUND, DUPLICATE,
            CHARTER_NOT_ACTIVATED, REFERENCED_STAKEHOLDER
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
        List<Charter> charters();

        Optional<Charter> findCharter(String code);

        void putCharter(Charter charter);

        List<Milestone> milestones(String charterCode);

        void putMilestone(Milestone milestone);

        List<Stakeholder> stakeholders(String charterCode);

        Optional<Stakeholder> findStakeholder(String id);

        void putStakeholder(Stakeholder stakeholder);
    }

    private final Repository repository;
    private final Instant now;

    public CharterService(Repository repository) {
        this(repository, Instant.now());
    }

    public CharterService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /** 创建立项单（默认 DRAFT；编号唯一）。 */
    public Charter create(String code, String name, String owner)
            throws RejectedException {
        if (repository.findCharter(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Charter charter = new Charter(code, name, owner, CharterStatus.DRAFT, null);
        repository.putCharter(charter);
        return charter;
    }

    /**
     * 状态流转（反例：非法跃迁拒绝）。
     *
     * <p>合法边：DRAFT→ACTIVATED→CLOSED 单向链；ACTIVATED 落地时打激活时刻。
     */
    public Charter transition(String code, CharterStatus target)
            throws RejectedException {
        Charter current = repository.findCharter(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Set<CharterStatus> allowed = TRANSITIONS.getOrDefault(current.status(), Set.of());
        if (!allowed.contains(target)) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        Charter next = new Charter(current.code(), current.name(), current.owner(),
                target, target == CharterStatus.ACTIVATED ? now : current.activatedAt());
        repository.putCharter(next);
        return next;
    }

    /**
     * 挂需求到立项单（反例：草稿态禁挂——激活后才可挂）。
     *
     * <p>本片只记录「立项单×需求」事实（内存端口），关联校验由后续需求链路切片。
     */
    public void attachRequirement(String charterCode, String requirementCode)
            throws RejectedException {
        Charter current = repository.findCharter(charterCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (current.status() != CharterStatus.ACTIVATED) {
            throw new RejectedException(RejectedException.Reason.CHARTER_NOT_ACTIVATED);
        }
        // 事实登记：里程碑名空间承载挂接记录（演示期内存态）
        repository.putMilestone(new Milestone("REQ:" + requirementCode, charterCode,
                requirementCode, java.math.BigDecimal.ZERO, now));
    }

    /** 创建里程碑（金额/日期最小集；金额非负由值对象保障）。 */
    public Milestone createMilestone(String code, String charterCode, String name,
            java.math.BigDecimal amount, Instant dueDate) throws RejectedException {
        if (repository.findCharter(charterCode).isEmpty()) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        boolean duplicate = repository.milestones(charterCode).stream()
                .anyMatch(m -> m.code().equals(code));
        if (duplicate) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Milestone milestone = new Milestone(code, charterCode, name, amount, dueDate);
        repository.putMilestone(milestone);
        return milestone;
    }

    /** 添加干系人（模板导入同一入口）。 */
    public Stakeholder addStakeholder(String id, String charterCode, String name,
            String role, Influence influence, String channel, boolean notifyEnabled)
            throws RejectedException {
        if (repository.findCharter(charterCode).isEmpty()) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        if (repository.findStakeholder(id).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Stakeholder stakeholder = new Stakeholder(id, charterCode, name, role, influence,
                channel, notifyEnabled, Set.of());
        repository.putStakeholder(stakeholder);
        return stakeholder;
    }

    /**
     * 干系人登记引用（通知/验收链路）。
     *
     * <p>被引用即禁删的判据来源（只增不减，同 M06 被引用需求禁删口径）。
     */
    public void addStakeholderReference(String id, String referencer)
            throws RejectedException {
        Stakeholder current = repository.findStakeholder(id)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Set<String> refs = new LinkedHashSet<>(current.referencedBy());
        refs.add(referencer);
        repository.putStakeholder(new Stakeholder(current.id(), current.charterCode(),
                current.name(), current.role(), current.influence(), current.channel(),
                current.notifyEnabled(), refs));
    }

    /**
     * 移除干系人（反例：被引用干系人禁删）。
     *
     * <p>通知链路口径：notifyEnabled=false 不等于移除——只停通知不停引用
     * （禁把“静音”当“删除”，否则链路失效不可追）。
     */
    public void removeStakeholder(String id) throws RejectedException {
        Stakeholder current = repository.findStakeholder(id)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (current.isReferenced()) {
            throw new RejectedException(RejectedException.Reason.REFERENCED_STAKEHOLDER);
        }
        repository.putStakeholder(new Stakeholder(current.id(), current.charterCode(),
                current.name(), current.role(), current.influence(), current.channel(),
                false, Set.of()));
    }

    /** 干系人列表（原型 m06-03 列表）。 */
    public List<Stakeholder> stakeholders(String charterCode) {
        return List.copyOf(repository.stakeholders(charterCode));
    }

    /** 立项单列表。 */
    public List<Charter> charters() {
        return List.copyOf(repository.charters());
    }

    /** 里程碑列表（原型 m06-02 时间轴）。 */
    public List<Milestone> milestones(String charterCode) {
        return List.copyOf(repository.milestones(charterCode));
    }
}
