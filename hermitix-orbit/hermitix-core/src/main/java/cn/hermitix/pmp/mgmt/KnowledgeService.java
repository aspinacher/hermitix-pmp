package cn.hermitix.pmp.mgmt;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 知识与经验领域（QA-16 切片；FR-M25「文档树、知识条目（含复盘经验沉淀）、报告汇聚与分享引用」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>文档树单父约束（{@link #createDoc}：父节点必须存在——PARENT_NOT_FOUND；
       循环挂接禁——同一父下重名拒 DUPLICATE）；</li>
 *   <li>经验条目来源关联必填（{@link #addKnowledge}：来源（事件/对象编号）空拒——
       SOURCE_REQUIRED，禁无据经验）；</li>
 *   <li>报告汇聚 hook 重放幂等（{@link #ingestReport}：同 reportId 重放返回原结果
       不产生第二条）；</li>
 *   <li>分享过期即拒（{@link #resolveShare}：过期/已撤销拒——SHARE_EXPIRED/SHARE_REVOKED）。</li>
 * </ul>
 */
public final class KnowledgeService {
    /** 文档树节点（单父）。 */
    public record DocNode(String code, String title, String parentCode, String author,
            Instant at) {
    }

    /** 知识条目（来源关联必填——禁无据经验）。 */
    public record KnowledgeItem(String code, String title, String content,
            String sourceRef, String author, Instant at) {
    }

    /** 汇聚报告（hook 投递；重放幂等）。 */
    public record ReportItem(String reportId, String title, String summary,
            Instant at) {
    }

    /** 分享引用（短时效；可撤销）。 */
    public record ShareRef(String shareId, String targetCode, String holder,
            Instant expiresAt, boolean revoked) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, PARENT_NOT_FOUND, SOURCE_REQUIRED,
            SHARE_EXPIRED, SHARE_REVOKED
        }

        private final Reason reason;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    /** 存储端口。 */
    public interface Repository {
        Optional<DocNode> findDoc(String code);

        void putDoc(DocNode node);

        List<DocNode> docs();

        Optional<KnowledgeItem> findKnowledge(String code);

        void putKnowledge(KnowledgeItem item);

        Optional<ReportItem> findReport(String reportId);

        void putReport(ReportItem report);

        Optional<ShareRef> findShare(String shareId);

        void putShare(ShareRef share);
    }

    private final Repository repository;
    private final Instant now;

    public KnowledgeService(Repository repository) {
        this(repository, Instant.now());
    }

    public KnowledgeService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /**
     * 建文档（反例：父节点必须存在——PARENT_NOT_FOUND；同父下重名拒 DUPLICATE）。
     */
    public DocNode createDoc(String code, String title, String parentCode, String author)
            throws RejectedException {
        if (parentCode != null) {
            DocNode parent = repository.findDoc(parentCode)
                    .orElseThrow(() -> new RejectedException(RejectedException.Reason.PARENT_NOT_FOUND));
            boolean siblingDuplicate = repository.docs().stream()
                    .anyMatch(d -> d.parentCode() != null
                            && d.parentCode().equals(parentCode)
                            && d.title().equals(title));
            if (siblingDuplicate) {
                throw new RejectedException(RejectedException.Reason.DUPLICATE);
            }
        }
        DocNode node = new DocNode(code, title, parentCode, author, now);
        repository.putDoc(node);
        return node;
    }

    /**
     * 经验条目（反例：来源关联必填——SOURCE_REQUIRED，禁无据经验）。
     */
    public KnowledgeItem addKnowledge(String code, String title, String content,
            String sourceRef, String author) throws RejectedException {
        if (sourceRef == null || sourceRef.isBlank()) {
            throw new RejectedException(RejectedException.Reason.SOURCE_REQUIRED);
        }
        if (repository.findKnowledge(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        KnowledgeItem item = new KnowledgeItem(code, title, content, sourceRef, author, now);
        repository.putKnowledge(item);
        return item;
    }

    /**
     * 报告汇聚（反例：hook 重放幂等——同 reportId 返回原结果不产生第二条）。
     */
    public ReportItem ingestReport(String reportId, String title, String summary) {
        Optional<ReportItem> existing = repository.findReport(reportId);
        if (existing.isPresent()) {
            return existing.get();  // 重放幂等
        }
        ReportItem report = new ReportItem(reportId, title, summary, now);
        repository.putReport(report);
        return report;
    }

    /** 分享引用（短时效 24h；可撤销）。 */
    public ShareRef createShare(String targetCode, String holder) throws RejectedException {
        requireTarget(targetCode);
        ShareRef share = new ShareRef("SH-" + targetCode + "-" + now.toEpochMilli(),
                targetCode, holder, now.plusSeconds(24 * 3600), false);
        repository.putShare(share);
        return share;
    }

    private void requireTarget(String targetCode) throws RejectedException {
        boolean exists = repository.findDoc(targetCode).isPresent()
                || repository.findKnowledge(targetCode).isPresent()
                || repository.findReport(targetCode).isPresent();
        if (!exists) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
    }

    /** 撤销分享。 */
    public ShareRef revokeShare(String shareId) throws RejectedException {
        ShareRef share = repository.findShare(shareId)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        ShareRef revoked = new ShareRef(share.shareId(), share.targetCode(), share.holder(),
                share.expiresAt(), true);
        repository.putShare(revoked);
        return revoked;
    }

    /**
     * 解析分享（反例：过期即拒 SHARE_EXPIRED／已撤销拒 SHARE_REVOKED）。
     */
    public ShareRef resolveShare(String shareId) throws RejectedException {
        ShareRef share = repository.findShare(shareId)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (share.revoked()) {
            throw new RejectedException(RejectedException.Reason.SHARE_REVOKED);
        }
        if (now.isAfter(share.expiresAt())) {
            throw new RejectedException(RejectedException.Reason.SHARE_EXPIRED);
        }
        return share;
    }

    /** 文档树列表。 */
    public List<DocNode> docs() {
        return List.copyOf(repository.docs());
    }
}
