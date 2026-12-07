package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.RequirementBaselineService;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface RequirementJpaRepository extends JpaRepository<RequirementEntity, String> {
}

interface BaselineSnapshotJpaRepository extends JpaRepository<BaselineSnapshotEntity, String> {
}

interface ChangeRequestJpaRepository extends JpaRepository<ChangeRequestEntity, String> {
}

interface DesignBaselineJpaRepository extends JpaRepository<DesignBaselineEntity, String> {
}

/**
 * Q1-P4：RequirementBaseline 域 JPA 适配器。
 * 启用开关：hermitix.persistence.requirement=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.requirement", havingValue = "jpa")
class RequirementBaselineJpaAdapter implements RequirementBaselineService.Repository {
    private final RequirementJpaRepository requirements;
    private final BaselineSnapshotJpaRepository baselines;
    private final ChangeRequestJpaRepository changeRequests;
    private final DesignBaselineJpaRepository designBaselines;

    RequirementBaselineJpaAdapter(RequirementJpaRepository requirements,
            BaselineSnapshotJpaRepository baselines, ChangeRequestJpaRepository changeRequests,
            DesignBaselineJpaRepository designBaselines) {
        this.requirements = requirements;
        this.baselines = baselines;
        this.changeRequests = changeRequests;
        this.designBaselines = designBaselines;
    }

    private static Set<String> csvToSet(String csv) {
        Set<String> set = new LinkedHashSet<>();
        if (csv != null && !csv.isBlank()) {
            set.addAll(Arrays.asList(csv.split(",")));
        }
        return set;
    }

    @Override
    public List<RequirementBaselineService.Requirement> requirements() {
        return requirements.findAll().stream().map(e -> new RequirementBaselineService.Requirement(
                e.code, e.title, RequirementBaselineService.RequirementLevel.valueOf(e.level),
                RequirementBaselineService.RequirementStatus.valueOf(e.status), e.proposer,
                e.updatedAt, csvToSet(e.referencedByCsv))).toList();
    }

    @Override
    public Optional<RequirementBaselineService.Requirement> findRequirement(String code) {
        return requirements.findById(code).map(e -> new RequirementBaselineService.Requirement(
                e.code, e.title, RequirementBaselineService.RequirementLevel.valueOf(e.level),
                RequirementBaselineService.RequirementStatus.valueOf(e.status), e.proposer,
                e.updatedAt, csvToSet(e.referencedByCsv)));
    }

    @Override
    public void putRequirement(RequirementBaselineService.Requirement r) {
        RequirementEntity e = new RequirementEntity();
        e.code = r.code();
        e.title = r.title();
        e.level = r.level().name();
        e.status = r.status().name();
        e.proposer = r.proposer();
        e.updatedAt = r.updatedAt();
        e.referencedByCsv = String.join(",", r.referencedBy());
        requirements.save(e);
    }

    @Override
    public List<RequirementBaselineService.BaselineSnapshot> baselines() {
        return baselines.findAll().stream().map(e -> new RequirementBaselineService.BaselineSnapshot(
                e.baselineCode, e.domain, e.version, e.projectCode, e.baselinedAt,
                e.operator, Arrays.asList(e.itemsCsv.split(",")), e.contentHash)).toList();
    }

    @Override
    public Optional<RequirementBaselineService.BaselineSnapshot> findBaseline(String code) {
        return baselines.findById(code).map(e -> new RequirementBaselineService.BaselineSnapshot(
                e.baselineCode, e.domain, e.version, e.projectCode, e.baselinedAt,
                e.operator, Arrays.asList(e.itemsCsv.split(",")), e.contentHash));
    }

    @Override
    public void putBaseline(RequirementBaselineService.BaselineSnapshot s) {
        BaselineSnapshotEntity e = new BaselineSnapshotEntity();
        e.baselineCode = s.baselineCode();
        e.domain = s.domain();
        e.version = s.version();
        e.projectCode = s.projectCode();
        e.baselinedAt = s.baselinedAt();
        e.operator = s.operator();
        e.itemsCsv = String.join(",", s.items());
        e.contentHash = s.contentHash();
        baselines.save(e);
    }

    @Override
    public List<RequirementBaselineService.ChangeRequest> changeRequests() {
        return changeRequests.findAll().stream().map(e -> new RequirementBaselineService.ChangeRequest(
                e.id, e.baselineCode, e.reason, e.applicant, e.filedAt, e.status)).toList();
    }

    @Override
    public void putChangeRequest(RequirementBaselineService.ChangeRequest cr) {
        ChangeRequestEntity e = new ChangeRequestEntity();
        e.id = cr.id();
        e.baselineCode = cr.baselineCode();
        e.reason = cr.reason();
        e.applicant = cr.applicant();
        e.filedAt = cr.filedAt();
        e.status = cr.status();
        changeRequests.save(e);
    }

    @Override
    public List<RequirementBaselineService.DesignBaseline> designBaselines() {
        return designBaselines.findAll().stream().map(e -> new RequirementBaselineService.DesignBaseline(
                e.code, e.designRef, RequirementBaselineService.DesignBaselineStatus.valueOf(e.status),
                e.submittedAt, e.operator, e.rejectReason)).toList();
    }

    @Override
    public Optional<RequirementBaselineService.DesignBaseline> findDesignBaseline(String code) {
        return designBaselines.findById(code).map(e -> new RequirementBaselineService.DesignBaseline(
                e.code, e.designRef, RequirementBaselineService.DesignBaselineStatus.valueOf(e.status),
                e.submittedAt, e.operator, e.rejectReason));
    }

    @Override
    public void putDesignBaseline(RequirementBaselineService.DesignBaseline d) {
        DesignBaselineEntity e = new DesignBaselineEntity();
        e.code = d.code();
        e.designRef = d.designRef();
        e.status = d.status().name();
        e.submittedAt = d.submittedAt();
        e.operator = d.operator();
        e.rejectReason = d.rejectReason();
        designBaselines.save(e);
    }
}
