package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.DefectService;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface DefectJpaRepository extends JpaRepository<DefectEntities.DefectEntity, String> {
}

interface EvidenceJpaRepository extends JpaRepository<DefectEntities.EvidenceEntity, String> {

    List<DefectEntities.EvidenceEntity> findByDefectCode(String defectCode);
}

/**
 * QA-54：缺陷域 JPA 适配器（Q1 模式扩展收官；双聚合）。
 * 启用开关：hermitix.persistence.defect=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.defect", havingValue = "jpa")
public class DefectJpaAdapter implements DefectService.Repository {

    private final DefectJpaRepository defects;
    private final EvidenceJpaRepository evidences;

    public DefectJpaAdapter(DefectJpaRepository defects,
            EvidenceJpaRepository evidences) {
        this.defects = defects;
        this.evidences = evidences;
    }

    private static java.util.Set<String> csvToSet(String csv) {
        // 空串守卫（QA-45 真实缺陷判据复用）
        if (csv == null || csv.isEmpty()) {
            return java.util.Set.of();
        }
        return java.util.Set.of(csv.split(","));
    }

    @Override
    public Optional<DefectService.Defect> find(String code) {
        return defects.findById(code).map(e -> new DefectService.Defect(
                e.code, e.title, e.severity, e.projectCode, DefectService.DefectStatus.valueOf(e.status),
                e.sourceCase, java.util.Set.copyOf(csvToSet(e.linkedCasesCsv)), e.verifyNote,
                e.reporter, e.at));
    }

    @Override
    public void put(DefectService.Defect defect) {
        DefectEntities.DefectEntity e = new DefectEntities.DefectEntity();
        e.code = defect.code();
        e.title = defect.title();
        e.severity = defect.severity();
        e.projectCode = defect.projectCode();
        e.status = defect.status().name();
        e.sourceCase = defect.sourceCase();
        e.linkedCasesCsv = String.join(",", defect.linkedCases());
        e.verifyNote = defect.verifyNote();
        e.reporter = defect.reporter();
        e.at = defect.at();
        defects.save(e);
    }

    @Override
    public List<DefectService.Defect> defects() {
        return defects.findAll().stream()
                .map(e -> new DefectService.Defect(e.code, e.title, e.severity, e.projectCode,
                        DefectService.DefectStatus.valueOf(e.status), e.sourceCase,
                        java.util.Set.copyOf(csvToSet(e.linkedCasesCsv)), e.verifyNote,
                        e.reporter, e.at))
                .toList();
    }

    @Override
    public void putEvidence(DefectService.Evidence evidence) {
        DefectEntities.EvidenceEntity e = new DefectEntities.EvidenceEntity();
        e.id = evidence.id();
        e.defectCode = evidence.defectCode();
        e.fileName = evidence.fileName();
        e.contentRef = evidence.contentRef();
        e.at = evidence.at();
        evidences.save(e);
    }

    @Override
    public List<DefectService.Evidence> evidences(String defectCode) {
        return evidences.findByDefectCode(defectCode).stream()
                .map(e -> new DefectService.Evidence(e.id, e.defectCode, e.fileName,
                        e.contentRef, e.at))
                .toList();
    }
}
