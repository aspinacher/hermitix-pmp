package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.RiskService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface RiskJpaRepository extends JpaRepository<RiskEntities.RiskEntity, String> {
}

interface BaselineArchivedJpaRepository extends JpaRepository<RiskEntities.BaselineArchivedEntity, String> {
}

/**
 * QA-35：风险域 JPA 适配器（Q1 模式扩展）。
 * 启用开关：hermitix.persistence.risk=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.risk", havingValue = "jpa")
public class RiskJpaAdapter implements RiskService.Repository {

    private final RiskJpaRepository risks;
    private final BaselineArchivedJpaRepository archived;

    public RiskJpaAdapter(RiskJpaRepository risks,
            BaselineArchivedJpaRepository archived) {
        this.risks = risks;
        this.archived = archived;
    }

    @Override
    public Optional<RiskService.Risk> find(String code) {
        return risks.findById(code).map(e -> new RiskService.Risk(e.code, e.title,
                e.level, e.state, e.projectCode, e.incidentCode, e.owner, e.at));
    }

    @Override
    public void put(RiskService.Risk risk) {
        RiskEntities.RiskEntity e = new RiskEntities.RiskEntity();
        e.code = risk.code();
        e.title = risk.title();
        e.level = risk.level();
        e.state = risk.state();
        e.projectCode = risk.projectCode();
        e.incidentCode = risk.incidentCode();
        e.owner = risk.owner();
        e.at = risk.at();
        risks.save(e);
    }

    @Override
    public List<RiskService.Risk> risks() {
        return risks.findAll().stream()
                .map(e -> new RiskService.Risk(e.code, e.title, e.level, e.state,
                        e.projectCode, e.incidentCode, e.owner, e.at))
                .toList();
    }

    @Override
    public void markBaselineArchived(String baselineCode) {
        RiskEntities.BaselineArchivedEntity e = new RiskEntities.BaselineArchivedEntity();
        e.baselineCode = baselineCode;
        archived.save(e);
    }

    @Override
    public boolean baselineArchived(String baselineCode) {
        return archived.existsById(baselineCode);
    }
}
