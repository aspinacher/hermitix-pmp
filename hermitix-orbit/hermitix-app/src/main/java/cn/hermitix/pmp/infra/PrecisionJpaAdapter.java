package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.PrecisionService;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface RecommendationJpaRepository extends JpaRepository<PrecisionEntities.RecommendationEntity, String> {
}

/**
 * QA-52：精准测试域 JPA 适配器（Q1 模式扩展；单聚合）。
 * 启用开关：hermitix.persistence.precision=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.precision", havingValue = "jpa")
public class PrecisionJpaAdapter implements PrecisionService.Repository {

    private final RecommendationJpaRepository recommendations;

    public PrecisionJpaAdapter(RecommendationJpaRepository recommendations) {
        this.recommendations = recommendations;
    }

    private static java.util.Set<String> csvToSet(String csv) {
        // 空串守卫（QA-45 csvToSet 真实缺陷判据复用）
        if (csv == null || csv.isEmpty()) {
            return java.util.Set.of();
        }
        return java.util.Set.of(csv.split(","));
    }

    @Override
    public List<PrecisionService.Recommendation> recommendations() {
        return recommendations.findAll().stream()
                .map(e -> new PrecisionService.Recommendation(e.code, e.changeRef,
                        List.copyOf(csvToSet(e.caseCodesCsv)),
                        PrecisionService.RecommendationStatus.valueOf(e.status),
                        e.reason, e.operator, e.decidedAt, e.failNote))
                .toList();
    }

    @Override
    public Optional<PrecisionService.Recommendation> find(String code) {
        return recommendations.findById(code).map(e -> new PrecisionService.Recommendation(
                e.code, e.changeRef, List.copyOf(csvToSet(e.caseCodesCsv)),
                PrecisionService.RecommendationStatus.valueOf(e.status),
                e.reason, e.operator, e.decidedAt, e.failNote));
    }

    @Override
    public void put(PrecisionService.Recommendation recommendation) {
        PrecisionEntities.RecommendationEntity e = new PrecisionEntities.RecommendationEntity();
        e.code = recommendation.code();
        e.changeRef = recommendation.changeRef();
        e.caseCodesCsv = String.join(",", recommendation.caseCodes());
        e.status = recommendation.status().name();
        e.reason = recommendation.reason();
        e.operator = recommendation.operator();
        e.decidedAt = recommendation.decidedAt();
        e.failNote = recommendation.failNote();
        recommendations.save(e);
    }
}
