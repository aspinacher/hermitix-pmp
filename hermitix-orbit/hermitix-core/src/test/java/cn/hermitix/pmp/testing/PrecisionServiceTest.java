package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.PrecisionService.Recommendation;
import cn.hermitix.pmp.testing.PrecisionService.RecommendationStatus;
import cn.hermitix.pmp.testing.PrecisionService.RejectedException;
import cn.hermitix.pmp.testing.PrecisionService.RejectedException.Reason;
import cn.hermitix.pmp.testing.PrecisionService.Repository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.LinkedHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PrecisionServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryRepository repository = new InMemoryRepository();
    private PrecisionService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Recommendation> data = new LinkedHashMap<>();

        @Override
        public List<Recommendation> recommendations() {
            return List.copyOf(data.values());
        }

        @Override
        public Optional<Recommendation> find(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void put(Recommendation recommendation) {
            data.put(recommendation.code(), recommendation);
        }
    }

    @BeforeEach
    void setUp() {
        service = new PrecisionService(repository, NOW);
    }

    @Test
    @DisplayName("正例：生成→已生成；采纳→已采纳（留痕）")
    void generateAndAdopt() throws Exception {
        Recommendation r = service.generate("REC-1", "CHG-1",
                List.of("CASE-01", "CASE-02"), "zhangqm", () -> true);
        assertEquals(RecommendationStatus.GENERATED, r.status());
        Recommendation adopted = service.adopt("REC-1", "lisi");
        assertEquals(RecommendationStatus.ADOPTED, adopted.status());
        assertEquals("lisi", adopted.operator());
    }

    @Test
    @DisplayName("反例：计算失败回草稿并留错误条，不伪造已生成（GENERATE_FAILED）")
    void generationFailureKeepsDraft() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.generate("REC-F", "CHG-1", List.of("CASE-01"),
                        "zhangqm", () -> false));
        assertEquals(Reason.GENERATE_FAILED, failure.reason());
        // 回草稿＋留错误条
        Recommendation after = repository.find("REC-F").orElseThrow();
        assertEquals(RecommendationStatus.DRAFT, after.status());
        assertEquals("计算失败", after.failNote());
    }

    @Test
    @DisplayName("反例：采纳幂等（IR-03——再次采纳同一集返回原结果不产生第二条留痕）")
    void adoptIsIdempotent() throws Exception {
        service.generate("REC-I", "CHG-1", List.of("CASE-01"), "zhangqm", () -> true);
        Recommendation first = service.adopt("REC-I", "lisi");
        Recommendation second = service.adopt("REC-I", "wangwu");
        assertEquals(first.decidedAt(), second.decidedAt());  // 返回原结果（时间不变）
        assertEquals("lisi", second.operator());  // 不产生第二条留痕
    }

    @Test
    @DisplayName("反例：驳回必录意见（IR-10——无意见提交拒）；有意见驳回成功")
    void rejectRequiresComment() throws Exception {
        service.generate("REC-R", "CHG-1", List.of("CASE-01"), "zhangqm", () -> true);
        RejectedException noComment = assertThrows(RejectedException.class,
                () -> service.reject("REC-R", "lisi", "  "));
        assertEquals(Reason.REJECT_REQUIRES_COMMENT, noComment.reason());
        Recommendation rejected = service.reject("REC-R", "lisi", "覆盖不足");
        assertEquals(RecommendationStatus.REJECTED, rejected.status());
        assertEquals("覆盖不足", rejected.reason());
    }

    @Test
    @DisplayName("反例：非法迁移拒绝且原状态不变（IR-05——已采纳→已驳回、已过期→已采纳）")
    void illegalTransitionsRejectedAndStateUnchanged() throws Exception {
        service.generate("REC-X", "CHG-1", List.of("CASE-01"), "zhangqm", () -> true);
        service.adopt("REC-X", "lisi");
        // 已采纳→已驳回（非法——已采纳不可逆）
        RejectedException adoptedToRejected = assertThrows(RejectedException.class,
                () -> service.reject("REC-X", "lisi", "改主意"));
        assertEquals(Reason.ILLEGAL_TRANSITION, adoptedToRejected.reason());
        assertEquals(RecommendationStatus.ADOPTED,
                repository.find("REC-X").orElseThrow().status());  // 原状态不变
        // 已生成→已过期（合法——变更被取代）
        service.generate("REC-Y", "CHG-2", List.of("CASE-02"), "zhangqm", () -> true);
        service.markStale("REC-Y");
        // 已过期→已采纳（非法，须走重新生成——STALE_READONLY）
        RejectedException staleToAdopted = assertThrows(RejectedException.class,
                () -> service.adopt("REC-Y", "lisi"));
        assertEquals(Reason.STALE_READONLY, staleToAdopted.reason());
    }

    @Test
    @DisplayName("正例：过期集只读（adopt/reject 拒）；重新生成新集，旧集保留备查")
    void staleReadonlyAndRegenerate() throws Exception {
        service.generate("REC-S", "CHG-1", List.of("CASE-01"), "zhangqm", () -> true);
        service.markStale("REC-S");
        // 过期集操作禁用
        RejectedException adopt = assertThrows(RejectedException.class,
                () -> service.adopt("REC-S", "lisi"));
        assertEquals(Reason.STALE_READONLY, adopt.reason());
        RejectedException reject = assertThrows(RejectedException.class,
                () -> service.reject("REC-S", "lisi", "x"));
        assertEquals(Reason.STALE_READONLY, reject.reason());
        // 旧集保留备查；新集（新编号）重新生成
        Recommendation fresh = service.generate("REC-S2", "CHG-2",
                List.of("CASE-01", "CASE-02"), "zhangqm", () -> true);
        assertEquals(RecommendationStatus.GENERATED, fresh.status());
        assertEquals(RecommendationStatus.STALE,
                repository.find("REC-S").orElseThrow().status());  // 旧集保留
    }
}
