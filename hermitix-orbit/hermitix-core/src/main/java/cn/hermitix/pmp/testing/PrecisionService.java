package cn.hermitix.pmp.testing;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 精准测试领域（QA-03 切片；FR-M24＋原型 m10-11 推荐集五态机）。
 *
 * <p>反例的机器化落点（交互规格 §3.1 五态表逐条）：
 * <ul>
 *   <li>非法迁移拒绝且原状态不变（IR-05——{@link #TRANSITIONS} 合法边表）；</li>
 *   <li>采纳幂等：再次采纳同一集返回原结果不产生第二条留痕（IR-03——{@link #adopt}）；</li>
 *   <li>驳回必录意见：无意见提交拒（IR-10——{@link #reject}，同 MGMT-04/QA-02 口径）；</li>
 *   <li>过期集只读：操作列禁用，只提供重新生成（{@link #markStale} 后 adopt/reject 拒）；</li>
 *   <li>计算失败回草稿并留错误条，不伪造已生成（{@link #failGeneration}）。</li>
 * </ul>
 */
public final class PrecisionService {
    /** 推荐集五态（规格 §3.1）。 */
    public enum RecommendationStatus {
        DRAFT("草稿"), GENERATED("已生成"), ADOPTED("已采纳"),
        REJECTED("已驳回"), STALE("已过期");

        private final String label;

        RecommendationStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 推荐集（关联变更＋推荐用例集＋留痕）。 */
    public record Recommendation(String code, String changeRef, List<String> caseCodes,
            RecommendationStatus status, String reason, String operator,
            Instant decidedAt, String failNote) {
    }

    /** 状态机合法边（IR-05 单一真源；终态/过期零出边）。 */
    private static final Map<RecommendationStatus, Set<RecommendationStatus>> TRANSITIONS = Map.of(
            RecommendationStatus.DRAFT, Set.of(RecommendationStatus.GENERATED),
            RecommendationStatus.GENERATED, Set.of(RecommendationStatus.ADOPTED,
                    RecommendationStatus.REJECTED, RecommendationStatus.STALE),
            RecommendationStatus.ADOPTED, Set.of(),
            RecommendationStatus.REJECTED, Set.of(),
            RecommendationStatus.STALE, Set.of());

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, ILLEGAL_TRANSITION, REJECT_REQUIRES_COMMENT,
            STALE_READONLY, DUPLICATE, GENERATE_FAILED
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
        List<Recommendation> recommendations();

        Optional<Recommendation> find(String code);

        void put(Recommendation recommendation);
    }

    private final Repository repository;
    private final Instant now;

    public PrecisionService(Repository repository) {
        this(repository, Instant.now());
    }

    public PrecisionService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /**
     * 生成推荐集（草稿→已生成；计算失败回草稿并留错误条，不伪造已生成）。
     *
     * <p>进入条件：用户选「关联变更」后点「生成推荐集」；generator 返回 false＝
     * 计算失败（回草稿＋failNote，留错误条）。
     */
    public Recommendation generate(String code, String changeRef, List<String> caseCodes,
            String operator, java.util.function.BooleanSupplier generator)
            throws RejectedException {
        Optional<Recommendation> existing = repository.find(code);
        if (existing.isPresent() && existing.get().status() != RecommendationStatus.DRAFT) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Recommendation draft = new Recommendation(code, changeRef,
                caseCodes == null ? List.of() : List.copyOf(caseCodes),
                RecommendationStatus.DRAFT, null, operator, null, null);
        boolean ok = generator.getAsBoolean();
        if (!ok) {
            // 计算失败→回草稿并留错误条，不伪造「已生成」
            Recommendation failed = new Recommendation(code, changeRef, List.of(),
                    RecommendationStatus.DRAFT, null, operator, null, "计算失败");
            repository.put(failed);
            throw new RejectedException(RejectedException.Reason.GENERATE_FAILED,
                    "计算失败，已回草稿并留错误条");
        }
        Recommendation generated = new Recommendation(code, changeRef, draft.caseCodes(),
                RecommendationStatus.GENERATED, null, operator, now, null);
        repository.put(generated);
        return generated;
    }

    /**
     * 采纳（已生成→已采纳；IR-03 幂等：已采纳再采纳同一集返回原结果不产生第二条留痕）。
     */
    public Recommendation adopt(String code, String operator) throws RejectedException {
        Recommendation current = repository.find(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (current.status() == RecommendationStatus.ADOPTED) {
            return current;  // IR-03 幂等：不产生第二条留痕
        }
        if (current.status() == RecommendationStatus.STALE) {
            throw new RejectedException(RejectedException.Reason.STALE_READONLY);
        }
        return transition(code, RecommendationStatus.ADOPTED, operator, null);
    }

    /**
     * 驳回（已生成→已驳回；IR-10：驳回必录意见，同缺陷驳回纪律）。
     */
    public Recommendation reject(String code, String operator, String reason)
            throws RejectedException {
        if (reason == null || reason.isBlank()) {
            throw new RejectedException(RejectedException.Reason.REJECT_REQUIRES_COMMENT);
        }
        Recommendation current = repository.find(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (current.status() == RecommendationStatus.STALE) {
            throw new RejectedException(RejectedException.Reason.STALE_READONLY);
        }
        return transition(code, RecommendationStatus.REJECTED, operator, reason);
    }

    /**
     * 标记过期（已生成→已过期；关联变更被合入/被取代）。
     *
     * <p>过期集仍可查看理由与采纳历史，但操作列禁用（adopt/reject 拒——STALE_READONLY），
     * 只提供「按新变更重新生成」（重新 generate 新推荐集，旧集保留备查）。
     */
    public Recommendation markStale(String code) throws RejectedException {
        return transition(code, RecommendationStatus.STALE, null, null);
    }

    private Recommendation transition(String code, RecommendationStatus target,
            String operator, String reason) throws RejectedException {
        Recommendation current = repository.find(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Set<RecommendationStatus> allowed = TRANSITIONS.getOrDefault(current.status(), Set.of());
        if (!allowed.contains(target)) {
            // IR-05：非法迁移一律拒绝且原状态不变
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        Recommendation next = new Recommendation(current.code(), current.changeRef(),
                current.caseCodes(), target, reason, operator, now, null);
        repository.put(next);
        return next;
    }

    /** 推荐集列表。 */
    public List<Recommendation> recommendations() {
        return List.copyOf(repository.recommendations());
    }
}
