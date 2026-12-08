package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.UiTestService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

interface UiCaseVersionJpaRepository extends JpaRepository<UiTestEntities.UiCaseVersionEntity, String> {
}

interface UiRunJpaRepository extends JpaRepository<UiTestEntities.UiRunEntity, String> {

    List<UiTestEntities.UiRunEntity> findByCaseCode(String caseCode);
}

interface VisualBaselineJpaRepository extends JpaRepository<UiTestEntities.VisualBaselineEntity, String> {

    java.util.Optional<UiTestEntities.VisualBaselineEntity> findByCaseCodeAndBreakpoint(
            String caseCode, String breakpoint);

    void deleteByCaseCodeAndBreakpoint(String caseCode, String breakpoint);
}

/**
 * QA-49：前端测试域 JPA 适配器（Q1 模式扩展；三聚合）。
 * 启用开关：hermitix.persistence.uitest=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.uitest", havingValue = "jpa")
// 事务边界：putBaseline 走派生删除查询（deleteByCaseCodeAndBreakpoint），无事务则 remove 不可靠。
@Transactional
public class UiTestJpaAdapter implements UiTestService.Repository {

    private final UiCaseVersionJpaRepository cases;
    private final UiRunJpaRepository runs;
    private final VisualBaselineJpaRepository baselines;

    public UiTestJpaAdapter(UiCaseVersionJpaRepository cases,
            UiRunJpaRepository runs, VisualBaselineJpaRepository baselines) {
        this.cases = cases;
        this.runs = runs;
        this.baselines = baselines;
    }

    @Override
    public Optional<UiTestService.UiCaseVersion> findCase(String code, int version) {
        return cases.findById(code + "|" + version)
                .map(e -> new UiTestService.UiCaseVersion(e.code, e.version, e.driver,
                        e.script, e.author, e.at));
    }

    @Override
    public int latestVersion(String code) {
        return cases.findAll().stream()
                .filter(e -> e.code.equals(code))
                .mapToInt(e -> e.version).max().orElse(0);
    }

    @Override
    public void putCase(UiTestService.UiCaseVersion uiCase) {
        UiTestEntities.UiCaseVersionEntity e = new UiTestEntities.UiCaseVersionEntity();
        e.caseKey = uiCase.code() + "|" + uiCase.version();
        e.code = uiCase.code();
        e.version = uiCase.version();
        e.driver = uiCase.driver();
        e.script = uiCase.script();
        e.author = uiCase.author();
        e.at = uiCase.at();
        cases.save(e);
    }

    @Override
    public List<UiTestService.UiRun> runs(String caseCode) {
        return runs.findByCaseCode(caseCode).stream()
                .map(e -> new UiTestService.UiRun(e.id, e.caseCode, e.caseVersion,
                        UiTestService.Driver.valueOf(e.driver), e.verdict,
                        e.assertionDetail, e.at))
                .toList();
    }

    @Override
    public void putRun(UiTestService.UiRun run) {
        UiTestEntities.UiRunEntity e = new UiTestEntities.UiRunEntity();
        e.id = run.id();
        e.caseCode = run.caseCode();
        e.caseVersion = run.caseVersion();
        e.driver = run.driver().name();
        e.verdict = run.verdict();
        e.assertionDetail = run.assertionDetail();
        e.at = run.at();
        runs.save(e);
    }

    @Override
    public Optional<UiTestService.VisualBaseline> findBaseline(String caseCode,
            String breakpoint) {
        return baselines.findByCaseCodeAndBreakpoint(caseCode, breakpoint)
                .map(e -> new UiTestService.VisualBaseline(e.caseCode, e.breakpoint,
                        e.checksum, e.approvedAt, e.approver));
    }

    @Override
    public void putBaseline(UiTestService.VisualBaseline baseline) {
        // 复合键 upsert（先删后存）
        baselines.deleteByCaseCodeAndBreakpoint(baseline.caseCode(), baseline.breakpoint());
        UiTestEntities.VisualBaselineEntity e = new UiTestEntities.VisualBaselineEntity();
        e.baselineKey = baseline.caseCode() + "|" + baseline.breakpoint();
        e.caseCode = baseline.caseCode();
        e.breakpoint = baseline.breakpoint();
        e.checksum = baseline.checksum();
        e.approvedAt = baseline.approvedAt();
        e.approver = baseline.approver();
        baselines.save(e);
    }
}
