package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.OpsService;
import java.util.Arrays;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface DiagRuleJpaRepository extends JpaRepository<OpsEntities.DiagRuleEntity, String> {
}

interface ResourcePoolJpaRepository extends JpaRepository<OpsEntities.ResourcePoolEntity, String> {
}

interface IncidentJpaRepository extends JpaRepository<OpsEntities.IncidentEntity, String> {
}

/**
 * QA-39：运维域 JPA 适配器（Q1 模式扩展）。
 * 启用开关：hermitix.persistence.ops=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.ops", havingValue = "jpa")
public class OpsJpaAdapter implements OpsService.Repository {

    private final DiagRuleJpaRepository rules;
    private final ResourcePoolJpaRepository pools;
    private final IncidentJpaRepository incidents;

    public OpsJpaAdapter(DiagRuleJpaRepository rules,
            ResourcePoolJpaRepository pools, IncidentJpaRepository incidents) {
        this.rules = rules;
        this.pools = pools;
        this.incidents = incidents;
    }

    @Override
    public List<OpsService.DiagRule> rules() {
        return rules.findAll().stream()
                .map(e -> new OpsService.DiagRule(e.code, e.condition, e.priority,
                        e.action, e.author, e.at))
                .toList();
    }

    @Override
    public void putRule(OpsService.DiagRule rule) {
        OpsEntities.DiagRuleEntity e = new OpsEntities.DiagRuleEntity();
        e.code = rule.code();
        e.condition = rule.condition();
        e.priority = rule.priority();
        e.action = rule.action();
        e.author = rule.author();
        e.at = rule.at();
        rules.save(e);
    }

    @Override
    public List<String> pool(String poolName) {
        return pools.findById(poolName)
                .map(e -> Arrays.asList(e.resourceCodesCsv.split(",")))
                .orElse(List.of());
    }

    @Override
    public void putPool(String poolName, List<String> resourceCodes) {
        OpsEntities.ResourcePoolEntity e = new OpsEntities.ResourcePoolEntity();
        e.poolName = poolName;
        e.resourceCodesCsv = String.join(",", resourceCodes);
        pools.save(e);
    }

    @Override
    public List<OpsService.Incident> incidents() {
        return incidents.findAll().stream()
                .map(e -> new OpsService.Incident(e.code, e.summary, e.level,
                        e.state, e.assignee, e.at))
                .toList();
    }

    @Override
    public void putIncident(OpsService.Incident incident) {
        OpsEntities.IncidentEntity e = new OpsEntities.IncidentEntity();
        e.code = incident.code();
        e.summary = incident.summary();
        e.level = incident.level();
        e.state = incident.state();
        e.assignee = incident.assignee();
        e.at = incident.at();
        incidents.save(e);
    }
}
