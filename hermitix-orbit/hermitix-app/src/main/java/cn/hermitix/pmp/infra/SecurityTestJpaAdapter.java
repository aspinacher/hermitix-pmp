package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.SecurityTestService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface SecCaseVersionJpaRepository extends JpaRepository<SecurityTestEntities.SecCaseVersionEntity, String> {
}

interface SecRunJpaRepository extends JpaRepository<SecurityTestEntities.SecRunEntity, String> {

    List<SecurityTestEntities.SecRunEntity> findByCaseCode(String caseCode);
}

interface SecEvidenceJpaRepository extends JpaRepository<SecurityTestEntities.SecEvidenceEntity, String> {

    List<SecurityTestEntities.SecEvidenceEntity> findByRunId(String runId);
}

/**
 * QA-50：安全测试域 JPA 适配器（Q1 模式扩展；三聚合）。
 * 启用开关：hermitix.persistence.sectest=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.sectest", havingValue = "jpa")
public class SecurityTestJpaAdapter implements SecurityTestService.Repository {

    private final SecCaseVersionJpaRepository cases;
    private final SecRunJpaRepository runs;
    private final SecEvidenceJpaRepository evidences;

    public SecurityTestJpaAdapter(SecCaseVersionJpaRepository cases,
            SecRunJpaRepository runs, SecEvidenceJpaRepository evidences) {
        this.cases = cases;
        this.runs = runs;
        this.evidences = evidences;
    }

    @Override
    public Optional<SecurityTestService.SecCaseVersion> findCase(String code, int version) {
        return cases.findById(code + "|" + version)
                .map(e -> new SecurityTestService.SecCaseVersion(e.code, e.version,
                        e.carrier, e.script, e.author, e.at));
    }

    @Override
    public int latestVersion(String code) {
        return cases.findAll().stream()
                .filter(e -> e.code.equals(code))
                .mapToInt(e -> e.version).max().orElse(0);
    }

    @Override
    public void putCase(SecurityTestService.SecCaseVersion secCase) {
        SecurityTestEntities.SecCaseVersionEntity e = new SecurityTestEntities.SecCaseVersionEntity();
        e.caseKey = secCase.code() + "|" + secCase.version();
        e.code = secCase.code();
        e.version = secCase.version();
        e.carrier = secCase.carrier();
        e.script = secCase.script();
        e.author = secCase.author();
        e.at = secCase.at();
        cases.save(e);
    }

    @Override
    public List<SecurityTestService.SecRun> runs(String caseCode) {
        return runs.findByCaseCode(caseCode).stream()
                .map(e -> new SecurityTestService.SecRun(e.id, e.caseCode, e.caseVersion,
                        SecurityTestService.Carrier.valueOf(e.carrier), e.verdict,
                        e.finding, e.at))
                .toList();
    }

    @Override
    public void putRun(SecurityTestService.SecRun run) {
        SecurityTestEntities.SecRunEntity e = new SecurityTestEntities.SecRunEntity();
        e.id = run.id();
        e.caseCode = run.caseCode();
        e.caseVersion = run.caseVersion();
        e.carrier = run.carrier().name();
        e.verdict = run.verdict();
        e.finding = run.finding();
        e.at = run.at();
        runs.save(e);
    }

    @Override
    public Optional<SecurityTestService.SecRun> findRun(String runId) {
        return runs.findById(runId).map(e -> new SecurityTestService.SecRun(
                e.id, e.caseCode, e.caseVersion,
                SecurityTestService.Carrier.valueOf(e.carrier), e.verdict,
                e.finding, e.at));
    }

    @Override
    public void putEvidence(SecurityTestService.SecEvidence evidence) {
        SecurityTestEntities.SecEvidenceEntity e = new SecurityTestEntities.SecEvidenceEntity();
        e.id = evidence.id();
        e.runId = evidence.runId();
        e.fileName = evidence.fileName();
        e.contentRef = evidence.contentRef();
        e.at = evidence.at();
        evidences.save(e);
    }

    @Override
    public List<SecurityTestService.SecEvidence> evidences(String runId) {
        return evidences.findByRunId(runId).stream()
                .map(e -> new SecurityTestService.SecEvidence(e.id, e.runId, e.fileName,
                        e.contentRef, e.at))
                .toList();
    }
}
