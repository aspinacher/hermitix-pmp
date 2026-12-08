package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.KnowledgeService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface DocNodeJpaRepository extends JpaRepository<KnowledgeEntities.DocNodeEntity, String> {
}

interface KnowledgeItemJpaRepository extends JpaRepository<KnowledgeEntities.KnowledgeItemEntity, String> {
}

interface ReportItemJpaRepository extends JpaRepository<KnowledgeEntities.ReportItemEntity, String> {
}

interface ShareRefJpaRepository extends JpaRepository<KnowledgeEntities.ShareRefEntity, String> {
}

/**
 * QA-36：知识域 JPA 适配器（Q1 模式扩展）。
 * 启用开关：hermitix.persistence.knowledge=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.knowledge", havingValue = "jpa")
public class KnowledgeJpaAdapter implements KnowledgeService.Repository {

    private final DocNodeJpaRepository docs;
    private final KnowledgeItemJpaRepository items;
    private final ReportItemJpaRepository reports;
    private final ShareRefJpaRepository shares;

    public KnowledgeJpaAdapter(DocNodeJpaRepository docs,
            KnowledgeItemJpaRepository items, ReportItemJpaRepository reports,
            ShareRefJpaRepository shares) {
        this.docs = docs;
        this.items = items;
        this.reports = reports;
        this.shares = shares;
    }

    @Override
    public Optional<KnowledgeService.DocNode> findDoc(String code) {
        return docs.findById(code).map(e -> new KnowledgeService.DocNode(
                e.code, e.title, e.parentCode, e.author, e.at));
    }

    @Override
    public void putDoc(KnowledgeService.DocNode node) {
        KnowledgeEntities.DocNodeEntity e = new KnowledgeEntities.DocNodeEntity();
        e.code = node.code();
        e.title = node.title();
        e.parentCode = node.parentCode();
        e.author = node.author();
        e.at = node.at();
        docs.save(e);
    }

    @Override
    public List<KnowledgeService.DocNode> docs() {
        return docs.findAll().stream()
                .map(e -> new KnowledgeService.DocNode(e.code, e.title, e.parentCode,
                        e.author, e.at))
                .toList();
    }

    @Override
    public Optional<KnowledgeService.KnowledgeItem> findKnowledge(String code) {
        return items.findById(code).map(e -> new KnowledgeService.KnowledgeItem(
                e.code, e.title, e.content, e.sourceRef, e.author, e.at));
    }

    @Override
    public void putKnowledge(KnowledgeService.KnowledgeItem item) {
        KnowledgeEntities.KnowledgeItemEntity e = new KnowledgeEntities.KnowledgeItemEntity();
        e.code = item.code();
        e.title = item.title();
        e.content = item.content();
        e.sourceRef = item.sourceRef();
        e.author = item.author();
        e.at = item.at();
        items.save(e);
    }

    @Override
    public Optional<KnowledgeService.ReportItem> findReport(String reportId) {
        return reports.findById(reportId).map(e -> new KnowledgeService.ReportItem(
                e.reportId, e.title, e.summary, e.at));
    }

    @Override
    public void putReport(KnowledgeService.ReportItem report) {
        KnowledgeEntities.ReportItemEntity e = new KnowledgeEntities.ReportItemEntity();
        e.reportId = report.reportId();
        e.title = report.title();
        e.summary = report.summary();
        e.at = report.at();
        reports.save(e);
    }

    @Override
    public Optional<KnowledgeService.ShareRef> findShare(String shareId) {
        return shares.findById(shareId).map(e -> new KnowledgeService.ShareRef(
                e.shareId, e.targetCode, e.holder, e.expiresAt, e.revoked));
    }

    @Override
    public void putShare(KnowledgeService.ShareRef share) {
        KnowledgeEntities.ShareRefEntity e = new KnowledgeEntities.ShareRefEntity();
        e.shareId = share.shareId();
        e.targetCode = share.targetCode();
        e.holder = share.holder();
        e.expiresAt = share.expiresAt();
        e.revoked = share.revoked();
        shares.save(e);
    }
}
