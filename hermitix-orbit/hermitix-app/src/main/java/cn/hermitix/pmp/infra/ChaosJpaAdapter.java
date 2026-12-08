package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.ChaosService;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface ChaosScenarioJpaRepository extends JpaRepository<ChaosEntities.ScenarioEntity, String> {
}

interface ChaosRunJpaRepository extends JpaRepository<ChaosEntities.RunRecordEntity, String> {

    List<ChaosEntities.RunRecordEntity> findByScenarioCode(String scenarioCode);
}

/**
 * QA-51：混沌域 JPA 适配器（Q1 模式扩展；双聚合）。
 * 启用开关：hermitix.persistence.chaos=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.chaos", havingValue = "jpa")
public class ChaosJpaAdapter implements ChaosService.Repository {

    private final ChaosScenarioJpaRepository scenarios;
    private final ChaosRunJpaRepository runs;

    public ChaosJpaAdapter(ChaosScenarioJpaRepository scenarios,
            ChaosRunJpaRepository runs) {
        this.scenarios = scenarios;
        this.runs = runs;
    }

    @Override
    public Optional<ChaosService.Scenario> findScenario(String code) {
        return scenarios.findById(code).map(e -> new ChaosService.Scenario(
                e.code, e.name, e.faultTemplate, e.steadyStateMetric, e.hypothesis,
                Arrays.asList(e.targetNodesCsv.split(",")), e.abortCondition,
                e.author, e.at));
    }

    @Override
    public void putScenario(ChaosService.Scenario scenario) {
        ChaosEntities.ScenarioEntity e = new ChaosEntities.ScenarioEntity();
        e.code = scenario.code();
        e.name = scenario.name();
        e.faultTemplate = scenario.faultTemplate();
        e.steadyStateMetric = scenario.steadyStateMetric();
        e.hypothesis = scenario.hypothesis();
        e.targetNodesCsv = String.join(",", scenario.targetNodes());
        e.abortCondition = scenario.abortCondition();
        e.author = scenario.author();
        e.at = scenario.at();
        scenarios.save(e);
    }

    @Override
    public List<ChaosService.RunRecord> runs(String scenarioCode) {
        return runs.findByScenarioCode(scenarioCode).stream()
                .map(e -> new ChaosService.RunRecord(e.id, e.scenarioCode, e.state,
                        e.injectionResult, e.rollbackNote, e.at))
                .toList();
    }

    @Override
    public void putRun(ChaosService.RunRecord run) {
        ChaosEntities.RunRecordEntity e = new ChaosEntities.RunRecordEntity();
        e.id = run.id();
        e.scenarioCode = run.scenarioCode();
        e.state = run.state();
        e.injectionResult = run.injectionResult();
        e.rollbackNote = run.rollbackNote();
        e.at = run.at();
        runs.save(e);
    }
}
