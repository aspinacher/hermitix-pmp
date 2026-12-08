package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.release.StubService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

interface StubInstanceJpaRepository extends JpaRepository<StubEntities.StubInstanceEntity, String> {
}

interface MatchRuleJpaRepository extends JpaRepository<StubEntities.MatchRuleEntity, String> {

    List<StubEntities.MatchRuleEntity> findByStubCode(String stubCode);

    void deleteByStubCode(String stubCode);
}

/**
 * QA-43：挡板域 JPA 适配器（Q1 模式扩展）。
 * 启用开关：hermitix.persistence.stub=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.stub", havingValue = "jpa")
// 事务边界：replaceRules 走派生删除查询（deleteByStubCode），无事务则 remove 不可靠。
@Transactional
public class StubJpaAdapter implements StubService.Repository {

    private final StubInstanceJpaRepository stubs;
    private final MatchRuleJpaRepository rules;

    public StubJpaAdapter(StubInstanceJpaRepository stubs,
            MatchRuleJpaRepository rules) {
        this.stubs = stubs;
        this.rules = rules;
    }

    @Override
    public Optional<StubService.StubInstance> findStub(String code) {
        return stubs.findById(code).map(e -> new StubService.StubInstance(
                e.code, e.name, e.state, e.currentRuleset, e.startedAt, e.operator));
    }

    @Override
    public void putStub(StubService.StubInstance instance) {
        StubEntities.StubInstanceEntity e = new StubEntities.StubInstanceEntity();
        e.code = instance.code();
        e.name = instance.name();
        e.state = instance.state();
        e.currentRuleset = instance.currentRuleset();
        e.startedAt = instance.startedAt();
        e.operator = instance.operator();
        stubs.save(e);
    }

    @Override
    public List<StubService.MatchRule> rules(String stubCode) {
        return rules.findByStubCode(stubCode).stream()
                .map(e -> new StubService.MatchRule(e.id, e.txType, e.matchCondition,
                        e.responseTemplate))
                .toList();
    }

    @Override
    public void replaceRules(String stubCode, List<StubService.MatchRule> incoming) {
        // 原子替换口径（先删后存——与领域事务性一致）
        rules.deleteByStubCode(stubCode);
        for (StubService.MatchRule rule : incoming) {
            StubEntities.MatchRuleEntity e = new StubEntities.MatchRuleEntity();
            e.id = rule.id();
            e.stubCode = stubCode;
            e.txType = rule.txType();
            e.matchCondition = rule.matchCondition();
            e.responseTemplate = rule.responseTemplate();
            rules.save(e);
        }
    }
}
