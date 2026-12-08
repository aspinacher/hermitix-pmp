package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.TraceabilityService;
import cn.hermitix.pmp.mgmt.RequirementBaselineService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface TraceCommentJpaRepository extends JpaRepository<TraceEntities.ReviewCommentEntity, String> {
}

/**
 * QA-55：追溯域 JPA 适配器（Q1 模式扩展；基线面委托 RequirementBaselineJpaAdapter——
 * 同源复用禁二次实现；评论独立表）。
 * 启用开关：hermitix.persistence.trace=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.trace", havingValue = "jpa")
public class TraceJpaAdapter implements TraceabilityService.Repository {

    private final RequirementBaselineJpaAdapter baselineAdapter;
    private final TraceCommentJpaRepository comments;

    public TraceJpaAdapter(RequirementBaselineJpaAdapter baselineAdapter,
            TraceCommentJpaRepository comments) {
        this.baselineAdapter = baselineAdapter;
        this.comments = comments;
    }

    @Override
    public List<RequirementBaselineService.Requirement> requirements() {
        return baselineAdapter.requirements();
    }

    @Override
    public Optional<RequirementBaselineService.BaselineSnapshot> findBaseline(String code) {
        return baselineAdapter.findBaseline(code);
    }

    @Override
    public List<RequirementBaselineService.BaselineSnapshot> baselines() {
        return baselineAdapter.baselines();
    }

    @Override
    public List<TraceabilityService.ReviewComment> comments() {
        return comments.findAll().stream()
                .map(e -> new TraceabilityService.ReviewComment(e.id, e.targetCode,
                        e.targetKind, e.author, e.content, e.at, e.resolved))
                .toList();
    }

    @Override
    public void putComment(TraceabilityService.ReviewComment comment) {
        TraceEntities.ReviewCommentEntity e = new TraceEntities.ReviewCommentEntity();
        e.id = comment.id();
        e.targetCode = comment.targetCode();
        e.targetKind = comment.targetKind();
        e.author = comment.author();
        e.content = comment.content();
        e.at = comment.at();
        e.resolved = comment.resolved();
        comments.save(e);
    }
}
