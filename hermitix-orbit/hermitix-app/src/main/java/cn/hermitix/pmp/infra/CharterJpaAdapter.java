package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.CharterService;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface CharterJpaRepository extends JpaRepository<CharterEntity, String> {
}

interface MilestoneJpaRepository extends JpaRepository<MilestoneEntity, String> {

    List<MilestoneEntity> findByCharterCode(String charterCode);

    void deleteByCharterCodeAndCode(String charterCode, String code);
}

interface StakeholderJpaRepository extends JpaRepository<StakeholderEntity, String> {

    List<StakeholderEntity> findByCharterCode(String charterCode);
}

/**
 * Charter 域 JPA 适配器（实现 core 的 Repository 端口；core 零依赖）。
 * 启用条件：hermitix.persistence.charter=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.charter", havingValue = "jpa")
class CharterJpaAdapter implements CharterService.Repository {
    private final CharterJpaRepository charters;
    private final MilestoneJpaRepository milestones;
    private final StakeholderJpaRepository stakeholders;

    CharterJpaAdapter(CharterJpaRepository charters, MilestoneJpaRepository milestones,
            StakeholderJpaRepository stakeholders) {
        this.charters = charters;
        this.milestones = milestones;
        this.stakeholders = stakeholders;
    }

    @Override
    public List<CharterService.Charter> charters() {
        return charters.findAll().stream().map(e -> new CharterService.Charter(
                e.code, e.name, e.owner,
                CharterService.CharterStatus.valueOf(e.status), e.activatedAt)).toList();
    }

    @Override
    public Optional<CharterService.Charter> findCharter(String code) {
        return charters.findById(code).map(e -> new CharterService.Charter(
                e.code, e.name, e.owner,
                CharterService.CharterStatus.valueOf(e.status), e.activatedAt));
    }

    @Override
    public void putCharter(CharterService.Charter charter) {
        CharterEntity e = new CharterEntity();
        e.code = charter.code();
        e.name = charter.name();
        e.owner = charter.owner();
        e.status = charter.status().name();
        e.activatedAt = charter.activatedAt();
        charters.save(e);
    }

    @Override
    public List<CharterService.Milestone> milestones(String charterCode) {
        return milestones.findByCharterCode(charterCode).stream().map(e ->
                new CharterService.Milestone(e.code, e.charterCode, e.name, e.amount,
                        e.dueDate)).toList();
    }

    @Override
    public void putMilestone(CharterService.Milestone milestone) {
        MilestoneEntity e = new MilestoneEntity();
        e.code = milestone.code();
        e.charterCode = milestone.charterCode();
        e.name = milestone.name();
        e.amount = milestone.amount();
        e.dueDate = milestone.dueDate();
        milestones.save(e);
    }

    @Override
    public List<CharterService.Stakeholder> stakeholders(String charterCode) {
        return stakeholders.findByCharterCode(charterCode).stream().map(e -> {
            Set<String> refs = new LinkedHashSet<>();
            if (e.referencedByCsv != null && !e.referencedByCsv.isBlank()) {
                for (String r : e.referencedByCsv.split(",")) {
                    refs.add(r.trim());
                }
            }
            return new CharterService.Stakeholder(e.id, e.charterCode, e.name, e.role,
                    CharterService.Influence.valueOf(e.influence), e.channel,
                    e.notifyEnabled, refs);
        }).toList();
    }

    @Override
    public Optional<CharterService.Stakeholder> findStakeholder(String id) {
        return stakeholders.findById(id).map(e -> {
            Set<String> refs = new LinkedHashSet<>();
            if (e.referencedByCsv != null && !e.referencedByCsv.isBlank()) {
                for (String r : e.referencedByCsv.split(",")) {
                    refs.add(r.trim());
                }
            }
            return new CharterService.Stakeholder(e.id, e.charterCode, e.name, e.role,
                    CharterService.Influence.valueOf(e.influence), e.channel,
                    e.notifyEnabled, refs);
        });
    }

    @Override
    public void putStakeholder(CharterService.Stakeholder s) {
        StakeholderEntity e = new StakeholderEntity();
        e.id = s.id();
        e.charterCode = s.charterCode();
        e.name = s.name();
        e.role = s.role();
        e.influence = s.influence().name();
        e.channel = s.channel();
        e.notifyEnabled = s.notifyEnabled();
        e.referencedByCsv = String.join(",", s.referencedBy());
        stakeholders.save(e);
    }
}
