package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.RequirementBaselineService.Requirement;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RequirementLevel;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RequirementStatus;
import cn.hermitix.pmp.mgmt.TraceQueryService.BrokenLink;
import cn.hermitix.pmp.mgmt.TraceQueryService.SearchHit;
import cn.hermitix.pmp.mgmt.TraceQueryService.TraceRow;
import cn.hermitix.pmp.testing.CaseService.CaseStatus;
import cn.hermitix.pmp.testing.CaseService.TestCase;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TraceQueryServiceTest {
    private final InMemoryRequirements requirements = new InMemoryRequirements();
    private final InMemoryCases cases = new InMemoryCases();
    private TraceQueryService service;

    private static final class InMemoryRequirements implements TraceQueryService.RequirementPort {
        private final List<Requirement> data = new java.util.ArrayList<>();

        @Override
        public List<Requirement> requirements() {
            return List.copyOf(data);
        }
    }

    private static final class InMemoryCases implements TraceQueryService.CasePort {
        private final List<TestCase> data = new java.util.ArrayList<>();

        @Override
        public List<TestCase> cases() {
            return List.copyOf(data);
        }
    }

    @BeforeEach
    void setUp() {
        service = new TraceQueryService(requirements, cases);
        requirements.data.add(new Requirement("FR-1", "登录", RequirementLevel.P1,
                RequirementStatus.DRAFT, "zhangqm",
                Instant.parse("2026-12-07T10:00:00Z"), Set.of()));
        requirements.data.add(new Requirement("FR-2", "登出", RequirementLevel.P2,
                RequirementStatus.DRAFT, "zhangqm",
                Instant.parse("2026-12-07T10:00:00Z"), Set.of()));
        cases.data.add(new TestCase("CASE-1", "登录用例", "FR-1", "PRJ-AP", 1, CaseStatus.DRAFT,
                Set.of()));
        cases.data.add(new TestCase("CASE-2", "孤儿用例", "FR-99", "PRJ-AP", 1, CaseStatus.DRAFT,
                Set.of()));
    }

    @Test
    @DisplayName("正例：追溯矩阵（需求×用例覆盖；双向一致）")
    void matrixCoversAndAccount() {
        List<TraceRow> rows = service.matrix();
        assertEquals(3, rows.size());  // FR-1/FR-2＋FR-99（断链需求单列）
        TraceRow fr1 = rows.stream().filter(r -> r.requirementCode().equals("FR-1"))
                .findFirst().orElseThrow();
        assertEquals(Set.of("CASE-1"), fr1.coveredByCases());
        assertTrue(fr1.brokenRefs().isEmpty());
    }

    @Test
    @DisplayName("反例：断链显式暴露（孤儿用例指向不存在需求；无用例覆盖的需求）")
    void brokenLinksExposed() {
        List<BrokenLink> links = service.brokenLinks();
        // CASE-2 指向 FR-99（不存在）＋ FR-2 无用例覆盖
        assertEquals(2, links.size());
        assertTrue(links.stream().anyMatch(l ->
                l.sourceCode().equals("CASE-2") && l.sourceKind().equals("CASE")));
        assertTrue(links.stream().anyMatch(l ->
                l.sourceCode().equals("FR-2") && l.reason().equals("需求无用例覆盖")));
    }

    @Test
    @DisplayName("正例：矩阵单列断链需求（缺口禁静默）")
    void matrixListsBrokenRequirement() {
        List<TraceRow> rows = service.matrix();
        TraceRow broken = rows.stream().filter(r -> r.requirementCode().equals("FR-99"))
                .findFirst().orElseThrow();
        assertEquals(Set.of("CASE-2"), broken.brokenRefs());
    }

    @Test
    @DisplayName("正例：关键词检索回带来源域＋对象编号（可定位原文）")
    void searchReturnsSource() {
        List<SearchHit> hits = service.search("登录");
        assertEquals(2, hits.size());
        assertTrue(hits.stream().anyMatch(h ->
                h.domain().equals("REQUIREMENT") && h.code().equals("FR-1")));
        assertTrue(hits.stream().anyMatch(h ->
                h.domain().equals("CASE") && h.code().equals("CASE-1")));
        // 空关键词返回空集（非空断言由调用方负责——服务端契约：空输入空集不报错）
        assertTrue(service.search("  ").isEmpty());
    }
}
