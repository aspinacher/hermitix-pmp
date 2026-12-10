package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.AutomationService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface SpecVersionJpaRepository extends JpaRepository<AutomationEntities.SpecVersionEntity, String> {
}

interface AutoRunJpaRepository extends JpaRepository<AutomationEntities.AutoRunEntity, String> {

    List<AutomationEntities.AutoRunEntity> findBySpecCode(String specCode);
}

interface FlakyMarkJpaRepository extends JpaRepository<AutomationEntities.FlakyMarkEntity, String> {
}

/**
 * QA-53：自动化域 JPA 适配器（Q1 模式扩展；三聚合）。
 * 启用开关：hermitix.persistence.automation=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.automation", havingValue = "jpa")
public class AutomationJpaAdapter implements AutomationService.Repository {

    private final SpecVersionJpaRepository specs;
    private final AutoRunJpaRepository runs;
    private final FlakyMarkJpaRepository flaky;

    public AutomationJpaAdapter(SpecVersionJpaRepository specs,
            AutoRunJpaRepository runs, FlakyMarkJpaRepository flaky) {
        this.specs = specs;
        this.runs = runs;
        this.flaky = flaky;
    }

    @Override
    public Optional<AutomationService.SpecVersion> findSpec(String code, int version) {
        return specs.findById(code + "|" + version)
                .map(e -> new AutomationService.SpecVersion(e.code, e.version, e.projectCode,
                        e.framework, e.script, e.author, e.at));
    }

    @Override
    public int latestVersion(String code) {
        return specs.findAll().stream()
                .filter(e -> e.code.equals(code))
                .mapToInt(e -> e.version).max().orElse(0);
    }

    @Override
    public void putSpec(AutomationService.SpecVersion spec) {
        AutomationEntities.SpecVersionEntity e = new AutomationEntities.SpecVersionEntity();
        e.specKey = spec.code() + "|" + spec.version();
        e.code = spec.code();
        e.version = spec.version();
        e.projectCode = spec.projectCode();
        e.framework = spec.framework();
        e.script = spec.script();
        e.author = spec.author();
        e.at = spec.at();
        specs.save(e);
    }

    @Override
    public List<AutomationService.AutoRun> runs(String specCode) {
        return runs.findBySpecCode(specCode).stream()
                .map(e -> new AutomationService.AutoRun(e.id, e.specCode, e.specVersion,
                        e.trigger, e.verdict, e.retryPolicy, e.attempt, e.flakyNote, e.at))
                .toList();
    }

    @Override
    public void putRun(AutomationService.AutoRun run) {
        AutomationEntities.AutoRunEntity e = new AutomationEntities.AutoRunEntity();
        e.id = run.id();
        e.specCode = run.specCode();
        e.specVersion = run.specVersion();
        e.trigger = run.trigger();
        e.verdict = run.verdict();
        e.retryPolicy = run.retryPolicy();
        e.attempt = run.attempt();
        e.flakyNote = run.flakyNote();
        e.at = run.at();
        runs.save(e);
    }

    @Override
    public boolean flakyMarked(String specCode) {
        return flaky.existsById(specCode);
    }

    @Override
    public void markFlaky(String specCode, String note) {
        AutomationEntities.FlakyMarkEntity e = new AutomationEntities.FlakyMarkEntity();
        e.specCode = specCode;
        e.note = note;
        flaky.save(e);
    }
}
