package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.mgmt.KnowledgeService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-36：知识域 jpa 模式 H2 往返（文档/知识条/汇报/分享四聚合）。
 */
@SpringBootTest(properties = "hermitix.persistence.knowledge=jpa")
class KnowledgeJpaAdapterIT {

    @Autowired
    private KnowledgeJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：知识域 H2 往返（文档/知识条/汇报/分享 round-trip）")
    void knowledgeRoundTrip() throws Exception {
        var service = new KnowledgeService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // 文档节点
        service.createDoc("DOC-J", "JPA 文档", null, "zhangqm");
        assertEquals("JPA 文档", adapter.findDoc("DOC-J").orElseThrow().title());
        // 知识条
        service.addKnowledge("KN-J", "JPA 知识", "内容", "FR-M25", "zhangqm");
        assertEquals("FR-M25", adapter.findKnowledge("KN-J").orElseThrow().sourceRef());
        // 汇报
        service.ingestReport("RP-J", "JPA 汇报", "摘要");
        assertEquals("摘要", adapter.findReport("RP-J").orElseThrow().summary());
        // 分享（shareId 服务端生成——回读用 resolveShare）
        KnowledgeService.ShareRef share = service.createShare("DOC-J", "lisi");
        assertEquals(false, adapter.findShare(share.shareId()).orElseThrow().revoked());
    }
}
