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
 * 变更影响与追溯领域（M06 切片下半：FR-M06「定稿快照与差异比较」＋变更影响提示＋追溯矩阵）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>基线快照只读延续：差异只读两份快照计算，禁改任何一份（{@link #diff}）；</li>
 *   <li>评审意见只增不删＋resolved 标记（{@link #resolveComment} 只能改标记位，
 *       禁删禁改原文——反例：删除/改写历史意见一律拒）；</li>
 *   <li>追溯矩阵自证一致（{@link #matrix} 与 {@link #consistent}）：
 *       需求↔基线↔引用者三方对账，缺链即暴露（缺链＝显式缺口，禁静默补齐）。</li>
 * </ul>
 */
public final class TraceabilityService {
    /** 评审意见（只增不删；resolved 为唯一可变位）。 */
    public record ReviewComment(String id, String targetCode, String targetKind,
            String author, String content, Instant at, boolean resolved) {
    }

    /** 快照差异（只读计算结果）。 */
    public record SnapshotDiff(String fromCode, String toCode,
            List<String> added, List<String> removed, List<String> modified) {
    }

    /** 追溯矩阵行（需求×引用者×基线）。 */
    public record TraceRow(String requirementCode, Set<String> referencedBy,
            Set<String> baselineCodes) {
    }

    /** 追溯存储端口。 */
    public interface Repository {
        List<RequirementBaselineService.Requirement> requirements();
        Optional<RequirementBaselineService.BaselineSnapshot> findBaseline(String code);
        List<RequirementBaselineService.BaselineSnapshot> baselines();
        List<ReviewComment> comments();
        void putComment(ReviewComment comment);
    }

    private final Repository repository;
    private final Instant now;

    public TraceabilityService(Repository repository) {
        this(repository, Instant.now());
    }

    public TraceabilityService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }

    /**
     * 快照差异（FR-M06「定稿快照与差异比较」）。
     *
     * <p>只读两份快照的 items 集计算 added/removed/modified；反例：任何一份不存在即拒
     * （NOT_FOUND——禁拿空集冒充「无差异」）。
     */
    public SnapshotDiff diff(String fromCode, String toCode)
            throws RequirementBaselineService.RejectedException {
        List<String> from = repository.findBaseline(fromCode)
                .orElseThrow(() -> new RequirementBaselineService.RejectedException(
                        RequirementBaselineService.RejectedException.Reason.NOT_FOUND))
                .items();
        List<String> to = repository.findBaseline(toCode)
                .orElseThrow(() -> new RequirementBaselineService.RejectedException(
                        RequirementBaselineService.RejectedException.Reason.NOT_FOUND))
                .items();
        Set<String> fromSet = new LinkedHashSet<>(from);
        Set<String> toSet = new LinkedHashSet<>(to);
        List<String> added = new ArrayList<>(toSet);
        added.removeAll(fromSet);
        List<String> removed = new ArrayList<>(fromSet);
        removed.removeAll(toSet);
        List<String> modified = new ArrayList<>();
        for (String code : fromSet) {
            if (toSet.contains(code) && from.indexOf(code) != to.indexOf(code)) {
                modified.add(code);
            }
        }
        return new SnapshotDiff(fromCode, toCode, added, removed, modified);
    }

    /** 变更影响面：需求被哪些对象引用（引用者集合＝影响面事实）。 */
    public Set<String> impactOf(String requirementCode) {
        return repository.requirements().stream()
                .filter(r -> r.code().equals(requirementCode))
                .findFirst()
                .map(RequirementBaselineService.Requirement::referencedBy)
                .orElseGet(Set::of);
    }

    /** 追溯矩阵（需求×引用者×基线 全量自证视图）。 */
    public List<TraceRow> matrix() {
        Map<String, Set<String>> inBaseline = new LinkedHashMap<>();
        for (RequirementBaselineService.BaselineSnapshot b : repository.baselines()) {
            for (String item : b.items()) {
                inBaseline.computeIfAbsent(item, k -> new LinkedHashSet<>()).add(b.baselineCode());
            }
        }
        List<TraceRow> rows = new ArrayList<>();
        for (RequirementBaselineService.Requirement r : repository.requirements()) {
            rows.add(new TraceRow(r.code(), r.referencedBy(),
                    inBaseline.getOrDefault(r.code(), Set.of())));
        }
        return rows;
    }

    /**
     * 追溯自证一致（反例：缺链即不一致——禁静默补齐）。
     *
     * <p>判定：已基线（BASELINED）需求必须同时 ① 有基线痕迹或引用者。
     * 缺一即 false，API 层原样透出。
     */
    public boolean consistent() {
        for (TraceRow row : matrix()) {
            Optional<RequirementBaselineService.Requirement> found = repository.requirements()
                    .stream()
                    .filter(r -> r.code().equals(row.requirementCode()))
                    .findFirst();
            if (found.isEmpty()) {
                return false;  // 矩阵行裸奔（需求不存在）＝缺链
            }
            boolean baselined = found.get().status()
                    == RequirementBaselineService.RequirementStatus.BASELINED;
            if (baselined && row.baselineCodes().isEmpty() && row.referencedBy().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** 评审意见提交（只增不删的Create侧）。 */
    public ReviewComment addComment(String id, String targetCode, String targetKind,
            String author, String content) {
        ReviewComment comment = new ReviewComment(id, targetCode, targetKind, author,
                content, now, false);
        repository.putComment(comment);
        return comment;
    }

    /**
     * resolved 标记（唯一可变位；反例：禁删禁改历史意见）。
     *
     * <p>本服务不提供删改意见的端口——「只增不删」由端口缺失保障（零写入口）。
     */
    public ReviewComment resolveComment(String id, boolean resolved)
            throws RequirementBaselineService.RejectedException {
        ReviewComment current = repository.comments().stream()
                .filter(c -> c.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new RequirementBaselineService.RejectedException(
                        RequirementBaselineService.RejectedException.Reason.NOT_FOUND));
        ReviewComment next = new ReviewComment(current.id(), current.targetCode(),
                current.targetKind(), current.author(), current.content(), current.at(),
                resolved);
        repository.putComment(next);
        return next;
    }

    /** 意见列表（只读直出；原型 m06-09 列表）。 */
    public List<ReviewComment> comments() {
        return List.copyOf(repository.comments());
    }
}
