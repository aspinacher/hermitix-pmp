package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.KnowledgeService.DocNode;
import cn.hermitix.pmp.mgmt.KnowledgeService.KnowledgeItem;
import cn.hermitix.pmp.mgmt.KnowledgeService.RejectedException;
import cn.hermitix.pmp.mgmt.KnowledgeService.RejectedException.Reason;
import cn.hermitix.pmp.mgmt.KnowledgeService.Repository;
import cn.hermitix.pmp.mgmt.KnowledgeService.ShareRef;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KnowledgeServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private KnowledgeService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, DocNode> docs = new LinkedHashMap<>();
        private final Map<String, KnowledgeItem> knowledge = new LinkedHashMap<>();
        private final Map<String, KnowledgeService.ReportItem> reports = new LinkedHashMap<>();
        private final Map<String, ShareRef> shares = new LinkedHashMap<>();

        @Override
        public Optional<DocNode> findDoc(String code) {
            return Optional.ofNullable(docs.get(code));
        }

        @Override
        public void putDoc(DocNode node) {
            docs.put(node.code(), node);
        }

        @Override
        public java.util.List<DocNode> docs() {
            return java.util.List.copyOf(docs.values());
        }

        @Override
        public Optional<KnowledgeItem> findKnowledge(String code) {
            return Optional.ofNullable(knowledge.get(code));
        }

        @Override
        public void putKnowledge(KnowledgeItem item) {
            knowledge.put(item.code(), item);
        }

        @Override
        public Optional<KnowledgeService.ReportItem> findReport(String reportId) {
            return Optional.ofNullable(reports.get(reportId));
        }

        @Override
        public void putReport(KnowledgeService.ReportItem report) {
            reports.put(report.reportId(), report);
        }

        @Override
        public Optional<ShareRef> findShare(String shareId) {
            return Optional.ofNullable(shares.get(shareId));
        }

        @Override
        public void putShare(ShareRef share) {
            shares.put(share.shareId(), share);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new KnowledgeService(repository, Instant.parse("2026-12-07T10:00:00Z"));
        service.createDoc("DOC-1", "项目手册", null, "zhangqm");
    }

    @Test
    @DisplayName("反例：文档树父节点必须存在（PARENT_NOT_FOUND）；同父重名拒")
    void docTreeConstraints() throws Exception {
        RejectedException noParent = assertThrows(RejectedException.class,
                () -> service.createDoc("DOC-2", "子文档", "DOC-NO", "zhangqm"));
        assertEquals(Reason.PARENT_NOT_FOUND, noParent.reason());
        service.createDoc("DOC-3", "子文档", "DOC-1", "zhangqm");
        RejectedException dup = assertThrows(RejectedException.class,
                () -> service.createDoc("DOC-4", "子文档", "DOC-1", "lisi"));
        assertEquals(Reason.DUPLICATE, dup.reason());
    }

    @Test
    @DisplayName("反例：经验条目来源关联必填（SOURCE_REQUIRED——禁无据经验）")
    void knowledgeRequiresSource() {
        RejectedException noSource = assertThrows(RejectedException.class,
                () -> service.addKnowledge("KN-1", "经验", "内容", "  ", "zhangqm"));
        assertEquals(Reason.SOURCE_REQUIRED, noSource.reason());
    }

    @Test
    @DisplayName("正例：经验条目（来源关联）＋报告汇聚 hook 重放幂等")
    void knowledgeAndReportIdempotent() throws Exception {
        KnowledgeItem item = service.addKnowledge("KN-2", "复盘经验", "内容", "S10-QA-02批",
                "zhangqm");
        assertEquals("S10-QA-02批", item.sourceRef());
        // hook 重放幂等
        service.ingestReport("RPT-1", "报告", "摘要");
        service.ingestReport("RPT-1", "报告", "摘要");  // 重放
        assertEquals(1, repository.reports.size());
    }

    @Test
    @DisplayName("反例：分享过期即拒（SHARE_EXPIRED）／已撤销拒（SHARE_REVOKED）")
    void shareLifecycle() throws Exception {
        ShareRef share = service.createShare("DOC-1", "lisi");
        assertTrue(service.resolveShare(share.shareId()) != null);
        // 撤销后拒
        service.revokeShare(share.shareId());
        RejectedException revoked = assertThrows(RejectedException.class,
                () -> service.resolveShare(share.shareId()));
        assertEquals(Reason.SHARE_REVOKED, revoked.reason());
        // 过期拒（24h 后）
        ShareRef share2 = service.createShare("DOC-1", "lisi");
        KnowledgeService later = new KnowledgeService(repository,
                Instant.parse("2026-12-08T10:01:00Z"));
        RejectedException expired = assertThrows(RejectedException.class,
                () -> later.resolveShare(share2.shareId()));
        assertEquals(Reason.SHARE_EXPIRED, expired.reason());
    }
}
