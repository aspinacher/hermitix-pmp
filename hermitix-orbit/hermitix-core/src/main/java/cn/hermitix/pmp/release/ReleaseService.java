package cn.hermitix.pmp.release;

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
 * 发布与验收领域（REL-01 切片；FR-M07「发布检查、验收单、客户签收与复盘关联」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>未全勾禁放行（{@link #release} 检查项全确认才可放行——CHECK_INCOMPLETE）；</li>
 *   <li>验收项未全过禁完成（{@link #completeAcceptance} 逐项签收全过才可完成——
       ACCEPTANCE_INCOMPLETE）；</li>
 *   <li>签收后只读（{@link #sign} 二次签收拒——SIGNED_ITEM_READONLY；
 *       已签收条目禁改，重新签收须显式 reopen）；</li>
 *   <li>复盘关联（{@link #linkRetrospective} 发布单可挂复盘，双向引用）。</li>
 * </ul>
 */
public final class ReleaseService {
    /** 检查项状态（原型 m07-01 结论列）。 */
    public enum CheckStatus {
        PENDING("PENDING"), PASSED("PASSED"), FAILED("FAILED");

        private final String label;

        CheckStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 发布单状态（原型 m07-02 状态列）。 */
    public enum ReleaseStatus {
        DRAFT("DRAFT"), RELEASED("RELEASED"), REJECTED("REJECTED");

        private final String label;

        ReleaseStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 签收结论（原型 m07-03 签收结论列）。 */
    public enum SignVerdict {
        PENDING("PENDING"), ACCEPTED("ACCEPTED"), RETURNED("RETURNED");

        private final String label;

        SignVerdict(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 检查项（编号/要点/状态/确认人）。 */
    public record CheckItem(String code, String title, String criteria,
            CheckStatus status, String confirmer, Instant confirmedAt) {
        public CheckItem {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(title, "title");
        }
    }

    /** 发布检查单（归属发布单；逐项确认）。 */
    public record CheckSheet(String releaseCode, List<CheckItem> items) {
        public boolean allConfirmed() {
            return !items.isEmpty() && items.stream()
                    .allMatch(i -> i.status() != CheckStatus.PENDING);
        }

        public boolean anyFailed() {
            return items.stream().anyMatch(i -> i.status() == CheckStatus.FAILED);
        }
    }

    /** 发布单（版本/环境/状态/遗留缺陷集合）。 */
    public record ReleaseOrder(String code, String version, String environment,
            ReleaseStatus status, String projectCode, Set<String> openDefects, String releaser,
            Instant releasedAt) {
    }

    /** 验收项（需求×签收结论；签收后只读）。 */
    public record AcceptanceItem(String requirementCode, SignVerdict verdict,
            Instant signedAt, String signer) {
    }

    /** 验收单（N:M 挂需求；逐项签收）。 */
    public record Acceptance(String code, String releaseCode,
            List<AcceptanceItem> items, boolean completed) {
        public boolean allAccepted() {
            return !items.isEmpty() && items.stream()
                    .allMatch(i -> i.verdict() == SignVerdict.ACCEPTED);
        }
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, CHECK_INCOMPLETE, CHECK_FAILED,
            ACCEPTANCE_INCOMPLETE, SIGNED_ITEM_READONLY, RELEASE_NOT_DRAFT,
            ACCEPTANCE_COMPLETED, REJECT_REASON_REQUIRED, PROJECT_REQUIRED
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
        List<ReleaseOrder> releases();

        Optional<ReleaseOrder> findRelease(String code);

        void putRelease(ReleaseOrder order);

        Optional<CheckSheet> findSheet(String releaseCode);

        void putSheet(CheckSheet sheet);

        List<Acceptance> acceptances(String releaseCode);

        Optional<Acceptance> findAcceptance(String code);

        void putAcceptance(Acceptance acceptance);

        List<String> retrospectives(String releaseCode);

        void putRetrospective(String releaseCode, String retroCode);
    }

    private final Repository repository;
    private final Instant now;

    public ReleaseService(Repository repository) {
        this(repository, Instant.now());
    }

    public ReleaseService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /** 创建发布单（草稿态；遗留缺陷集合随 M11 切片挂入，本片先建空集）。 */
    public ReleaseOrder create(String code, String version, String environment,
            String projectCode) throws RejectedException {
        if (repository.findRelease(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        // 项目归属必填（2026-12-08 治理批）：发布单无项目归属则既无法按项目裁剪条目，
        // 也无法按项目视图判定授权（项目上下文为空→只认全局角色），发布本就是项目级活动。
        if (projectCode == null || projectCode.isBlank()) {
            throw new RejectedException(RejectedException.Reason.PROJECT_REQUIRED);
        }
        ReleaseOrder order = new ReleaseOrder(code, version, environment,
                ReleaseStatus.DRAFT, projectCode, Set.of(), null, null);
        repository.putRelease(order);
        return order;
    }

    /** 建检查单（逐项待确认初始态）。 */
    public CheckSheet createSheet(String releaseCode, List<String> itemCodes)
            throws RejectedException {
        if (repository.findRelease(releaseCode).isEmpty()) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        if (repository.findSheet(releaseCode).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        List<CheckItem> items = new ArrayList<>();
        for (String code : itemCodes) {
            items.add(new CheckItem(code, code, "", CheckStatus.PENDING, null, null));
        }
        CheckSheet sheet = new CheckSheet(releaseCode, List.copyOf(items));
        repository.putSheet(sheet);
        return sheet;
    }

    /** 逐项确认（反例：已放行发布单禁改检查项——RELEASE_NOT_DRAFT）。 */
    public CheckSheet confirm(String releaseCode, String itemCode,
            CheckStatus status, String confirmer) throws RejectedException {
        ReleaseOrder order = repository.findRelease(releaseCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (order.status() != ReleaseStatus.DRAFT) {
            throw new RejectedException(RejectedException.Reason.RELEASE_NOT_DRAFT);
        }
        CheckSheet sheet = repository.findSheet(releaseCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        List<CheckItem> next = new ArrayList<>();
        boolean found = false;
        for (CheckItem item : sheet.items()) {
            if (item.code().equals(itemCode)) {
                next.add(new CheckItem(item.code(), item.title(), item.criteria(),
                        status, confirmer, now));
                found = true;
            } else {
                next.add(item);
            }
        }
        if (!found) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        CheckSheet updated = new CheckSheet(releaseCode, List.copyOf(next));
        repository.putSheet(updated);
        return updated;
    }

    /**
     * 放行（反例：未全勾禁放行＋有失败项禁放行）。
     *
     * <p>全部确认（allConfirmed）且零失败项才可放行；放行后检查单冻结
     * （confirm 对非草稿发布单拒——RELEASE_NOT_DRAFT）。
     */
    public ReleaseOrder release(String code, String releaser)
            throws RejectedException {
        ReleaseOrder order = repository.findRelease(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (order.status() != ReleaseStatus.DRAFT) {
            throw new RejectedException(RejectedException.Reason.RELEASE_NOT_DRAFT);
        }
        CheckSheet sheet = repository.findSheet(code).orElseThrow();
        if (!sheet.allConfirmed()) {
            throw new RejectedException(RejectedException.Reason.CHECK_INCOMPLETE);
        }
        if (sheet.anyFailed()) {
            throw new RejectedException(RejectedException.Reason.CHECK_FAILED);
        }
        ReleaseOrder next = new ReleaseOrder(order.code(), order.version(),
                order.environment(), ReleaseStatus.RELEASED, order.projectCode(),
                order.openDefects(), releaser, now);
        repository.putRelease(next);
        return next;
    }

    /**
     * 驳回发布单（DRAFT→REJECTED；驳回意见必填）。
     *
     * <p>2026-12-08 治理批补齐：REJECTED 状态枚举此前无任何产生路径（发布域只有放行口），
     * 导致审批中心的「发布驳回」只能绕过本域直接改状态。现本域提供合法驳回口，
     * 审批动作经本方法转调（禁审批中心自行改状态——FR-M28 动作转调各域既有流转）。
     *
     * <p>反例：意见空拒（REJECT_REASON_REQUIRED）；已决（非 DRAFT）禁再驳回（RELEASE_NOT_DRAFT）。
     */
    public ReleaseOrder reject(String code, String reason, String operator)
            throws RejectedException {
        if (reason == null || reason.isBlank()) {
            throw new RejectedException(RejectedException.Reason.REJECT_REASON_REQUIRED);
        }
        ReleaseOrder order = repository.findRelease(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (order.status() != ReleaseStatus.DRAFT) {
            throw new RejectedException(RejectedException.Reason.RELEASE_NOT_DRAFT);
        }
        ReleaseOrder next = new ReleaseOrder(order.code(), order.version(),
                order.environment(), ReleaseStatus.REJECTED, order.projectCode(),
                order.openDefects(), operator, now);
        repository.putRelease(next);
        return next;
    }

    /** 建验收单（N:M 挂需求；初始全部待签收）。 */
    public Acceptance openAcceptance(String code, String releaseCode,
            List<String> requirementCodes) throws RejectedException {
        if (repository.findRelease(releaseCode).isEmpty()) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        if (repository.findAcceptance(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        List<AcceptanceItem> items = new ArrayList<>();
        for (String req : requirementCodes) {
            items.add(new AcceptanceItem(req, SignVerdict.PENDING, null, null));
        }
        Acceptance acceptance = new Acceptance(code, releaseCode,
                List.copyOf(items), false);
        repository.putAcceptance(acceptance);
        return acceptance;
    }

    /**
     * 逐项签收（反例：签收后只读）。
     *
     * <p>已签收（ACCEPTED/RETURNED 终态）条目禁二次签收；
     * 需重签须先 {@link #reopenItem}。
     */
    public Acceptance sign(String acceptanceCode, String requirementCode,
            SignVerdict verdict, String signer) throws RejectedException {
        Acceptance acceptance = repository.findAcceptance(acceptanceCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (acceptance.completed()) {
            throw new RejectedException(RejectedException.Reason.ACCEPTANCE_COMPLETED);
        }
        List<AcceptanceItem> next = new ArrayList<>();
        boolean found = false;
        for (AcceptanceItem item : acceptance.items()) {
            if (item.requirementCode().equals(requirementCode)) {
                if (item.verdict() != SignVerdict.PENDING) {
                    throw new RejectedException(
                            RejectedException.Reason.SIGNED_ITEM_READONLY);
                }
                next.add(new AcceptanceItem(requirementCode, verdict, now, signer));
                found = true;
            } else {
                next.add(item);
            }
        }
        if (!found) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        Acceptance updated = new Acceptance(acceptance.code(),
                acceptance.releaseCode(), List.copyOf(next), false);
        repository.putAcceptance(updated);
        return updated;
    }

    /** 重开签收项（显式 reopen 后才能重签——签收后只读的合法解除路径）。 */
    public Acceptance reopenItem(String acceptanceCode, String requirementCode)
            throws RejectedException {
        Acceptance acceptance = repository.findAcceptance(acceptanceCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (acceptance.completed()) {
            throw new RejectedException(RejectedException.Reason.ACCEPTANCE_COMPLETED);
        }
        List<AcceptanceItem> next = new ArrayList<>();
        boolean found = false;
        for (AcceptanceItem item : acceptance.items()) {
            if (item.requirementCode().equals(requirementCode)) {
                next.add(new AcceptanceItem(requirementCode, SignVerdict.PENDING,
                        null, null));
                found = true;
            } else {
                next.add(item);
            }
        }
        if (!found) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        Acceptance updated = new Acceptance(acceptance.code(),
                acceptance.releaseCode(), List.copyOf(next), false);
        repository.putAcceptance(updated);
        return updated;
    }

    /**
     * 完成验收（反例：验收项未全过禁完成）。
     *
     * <p>全部 ACCEPTED 才可完成；完成后验收单只读（sign/reopen 对
     * 已完成单拒——ACCEPTANCE_COMPLETED）。
     */
    public Acceptance completeAcceptance(String code) throws RejectedException {
        Acceptance acceptance = repository.findAcceptance(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (!acceptance.allAccepted()) {
            throw new RejectedException(RejectedException.Reason.ACCEPTANCE_INCOMPLETE);
        }
        Acceptance next = new Acceptance(acceptance.code(),
                acceptance.releaseCode(), acceptance.items(), true);
        repository.putAcceptance(next);
        return next;
    }

    /** 复盘关联（发布单挂复盘码；双向引用由查询侧对账）。 */
    public void linkRetrospective(String releaseCode, String retroCode)
            throws RejectedException {
        repository.findRelease(releaseCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        repository.putRetrospective(releaseCode, retroCode);
    }

    /** 发布单列表。 */
    public List<ReleaseOrder> releases() {
        return List.copyOf(repository.releases());
    }

    /**
     * 按编号查发布单（2026-12-08 治理批新增：接口侧权限判定需按发布单反查所属项目）。
     *
     * <p>发布单带 {@code projectCode}，故按单号即可得到项目上下文——供授权判定使用项目视图。
     */
    public Optional<ReleaseOrder> findRelease(String code) {
        return repository.findRelease(code);
    }

    /**
     * 按编号查验收单（2026-12-08 治理批新增：验收单无 projectCode，需经 releaseCode 两级反查）。
     */
    public Optional<Acceptance> findAcceptance(String code) {
        return repository.findAcceptance(code);
    }

    /** 验收单列表。 */
    public List<Acceptance> acceptances(String releaseCode) {
        return List.copyOf(repository.acceptances(releaseCode));
    }

    /** 复盘关联列表。 */
    public List<String> retrospectives(String releaseCode) {
        return List.copyOf(repository.retrospectives(releaseCode));
    }
}
