package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.release.ReleaseService;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

interface ReleaseOrderJpaRepository extends JpaRepository<ReleaseOrderEntity, String> {
}

interface CheckItemJpaRepository extends JpaRepository<CheckItemEntity, String> {

    List<CheckItemEntity> findByReleaseCode(String releaseCode);

    void deleteByReleaseCode(String releaseCode);
}

interface AcceptanceItemJpaRepository extends JpaRepository<AcceptanceItemEntity, String> {

    List<AcceptanceItemEntity> findByAcceptanceCode(String acceptanceCode);

    void deleteByAcceptanceCode(String acceptanceCode);
}

interface AcceptanceJpaRepository extends JpaRepository<AcceptanceEntity, String> {

    List<AcceptanceEntity> findByReleaseCode(String releaseCode);
}

interface RetrospectiveJpaRepository extends JpaRepository<RetrospectiveEntity, String> {

    List<RetrospectiveEntity> findByReleaseCode(String releaseCode);
}

/**
 * Q1-P4：release 域 JPA 适配器。
 * 启用开关：hermitix.persistence.release=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.release", havingValue = "jpa")
// 事务边界：putSheet／验收项替换走派生删除查询（deleteBy…），无事务则 remove 不可靠。
@Transactional
class ReleaseJpaAdapter implements ReleaseService.Repository {
    private final ReleaseOrderJpaRepository releases;
    private final CheckItemJpaRepository checkItems;
    private final AcceptanceJpaRepository acceptances;
    private final AcceptanceItemJpaRepository acceptanceItems;
    private final RetrospectiveJpaRepository retrospectives;

    ReleaseJpaAdapter(ReleaseOrderJpaRepository releases, CheckItemJpaRepository checkItems,
            AcceptanceJpaRepository acceptances, AcceptanceItemJpaRepository acceptanceItems,
            RetrospectiveJpaRepository retrospectives) {
        this.releases = releases;
        this.checkItems = checkItems;
        this.acceptances = acceptances;
        this.acceptanceItems = acceptanceItems;
        this.retrospectives = retrospectives;
    }

    private static Set<String> csvToSet(String csv) {
        Set<String> set = new LinkedHashSet<>();
        if (csv != null && !csv.isBlank()) {
            set.addAll(Arrays.asList(csv.split(",")));
        }
        return set;
    }

    @Override
    public List<ReleaseService.ReleaseOrder> releases() {
        return releases.findAll().stream().map(ReleaseJpaAdapter::toOrder).toList();
    }

    private static ReleaseService.ReleaseOrder toOrder(ReleaseOrderEntity e) {
        return new ReleaseService.ReleaseOrder(e.code, e.version, e.environment,
                ReleaseService.ReleaseStatus.valueOf(e.status), e.projectCode,
                csvToSet(e.openDefectsCsv), e.releaser, e.releasedAt);
    }

    @Override
    public Optional<ReleaseService.ReleaseOrder> findRelease(String code) {
        return releases.findById(code).map(ReleaseJpaAdapter::toOrder);
    }

    @Override
    public void putRelease(ReleaseService.ReleaseOrder order) {
        ReleaseOrderEntity e = new ReleaseOrderEntity();
        e.code = order.code();
        e.version = order.version();
        e.environment = order.environment();
        e.status = order.status().name();
        e.projectCode = order.projectCode();
        e.openDefectsCsv = String.join(",", order.openDefects());
        e.releaser = order.releaser();
        e.releasedAt = order.releasedAt();
        releases.save(e);
    }

    @Override
    public Optional<ReleaseService.CheckSheet> findSheet(String releaseCode) {
        List<ReleaseService.CheckItem> items = checkItems.findByReleaseCode(releaseCode).stream()
                .map(e -> new ReleaseService.CheckItem(e.itemCode, e.title, e.criteria,
                        ReleaseService.CheckStatus.valueOf(e.status), e.confirmer,
                        e.confirmedAt)).toList();
        if (items.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new ReleaseService.CheckSheet(releaseCode, List.copyOf(items)));
    }

    @Override
    public void putSheet(ReleaseService.CheckSheet sheet) {
        checkItems.deleteByReleaseCode(sheet.releaseCode());
        for (ReleaseService.CheckItem item : sheet.items()) {
            CheckItemEntity e = new CheckItemEntity();
            e.id = sheet.releaseCode() + "/" + item.code();
            e.releaseCode = sheet.releaseCode();
            e.itemCode = item.code();
            e.title = item.title();
            e.criteria = item.criteria();
            e.status = item.status().name();
            e.confirmer = item.confirmer();
            e.confirmedAt = item.confirmedAt();
            checkItems.save(e);
        }
    }

    @Override
    public List<ReleaseService.Acceptance> acceptances(String releaseCode) {
        List<ReleaseService.Acceptance> result = new java.util.ArrayList<>();
        for (AcceptanceEntity entity : acceptances.findByReleaseCode(releaseCode)) {
            result.add(toAcceptance(entity.code));
        }
        return result;
    }

    private ReleaseService.Acceptance toAcceptance(String code) {
        Optional<AcceptanceEntity> head = acceptances.findById(code);
        if (head.isEmpty()) {
            return new ReleaseService.Acceptance(code, "", List.of(), false);
        }
        List<ReleaseService.AcceptanceItem> items = acceptanceItems
                .findByAcceptanceCode(code).stream()
                .map(e -> new ReleaseService.AcceptanceItem(e.requirementCode,
                        ReleaseService.SignVerdict.valueOf(e.verdict), e.signedAt, e.signer))
                .toList();
        return new ReleaseService.Acceptance(code, head.get().releaseCode,
                List.copyOf(items), head.get().completed);
    }

    @Override
    public Optional<ReleaseService.Acceptance> findAcceptance(String code) {
        if (acceptances.findById(code).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(toAcceptance(code));
    }

    @Override
    public void putAcceptance(ReleaseService.Acceptance a) {
        AcceptanceEntity head = new AcceptanceEntity();
        head.code = a.code();
        head.releaseCode = a.releaseCode();
        head.completed = a.completed();
        acceptances.save(head);
        acceptanceItems.deleteByAcceptanceCode(a.code());
        for (ReleaseService.AcceptanceItem item : a.items()) {
            AcceptanceItemEntity e = new AcceptanceItemEntity();
            e.id = a.code() + "/" + item.requirementCode();
            e.acceptanceCode = a.code();
            e.requirementCode = item.requirementCode();
            e.verdict = item.verdict().name();
            e.signedAt = item.signedAt();
            e.signer = item.signer();
            acceptanceItems.save(e);
        }
    }

    @Override
    public List<String> retrospectives(String releaseCode) {
        return retrospectives.findByReleaseCode(releaseCode).stream()
                .map(e -> e.retroCode).toList();
    }

    @Override
    public void putRetrospective(String releaseCode, String retroCode) {
        RetrospectiveEntity e = new RetrospectiveEntity();
        e.id = releaseCode + "/" + retroCode;
        e.releaseCode = releaseCode;
        e.retroCode = retroCode;
        retrospectives.save(e);
    }
}
