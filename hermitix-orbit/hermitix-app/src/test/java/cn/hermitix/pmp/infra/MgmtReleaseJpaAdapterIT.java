package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.RequirementBaselineService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

/** Q1-P4：mgmt requirement＋review＋release 三域 jpa 模式验证（H2 往返）。 */
@SpringBootTest(properties = {
        "hermitix.persistence.requirement=jpa",
        "hermitix.persistence.review=jpa",
        "hermitix.persistence.release=jpa",
        "spring.datasource.url=jdbc:h2:mem:q1p4;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
})
@TestPropertySource(properties = "spring.autoconfigure.exclude=")
class MgmtReleaseJpaAdapterIT {

    @Autowired
    private RequirementBaselineJpaAdapter requirementAdapter;
    @Autowired
    private ReviewJpaAdapter reviewAdapter;
    @Autowired
    private ReleaseJpaAdapter releaseAdapter;

    @Test
    @DisplayName("jpa 模式：requirement 域 H2 往返（需求＋基线快照 items/csv 序列化）")
    void requirementRoundTrip() throws Exception {
        var service = new RequirementBaselineService(requirementAdapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        service.createRequirement("FR-J", "JPA 示范",
                RequirementBaselineService.RequirementLevel.P1, "zhangqm");
        service.transition("FR-J", RequirementBaselineService.RequirementStatus.REVIEWING);
        service.createBaseline("BL-J", "REQ", "PRJ-J1", List.of("FR-J"), "zhangqm");
        assertEquals(1, requirementAdapter.baselines().size());
        assertEquals(List.of("FR-J"),
                requirementAdapter.findBaseline("BL-J").orElseThrow().items());
        // projectCode 持久化回读（字段打通闭环——H2 落库后 round-trip）
        assertEquals("PRJ-J1",
                requirementAdapter.findBaseline("BL-J").orElseThrow().projectCode());
    }

    @Test
    @DisplayName("jpa 模式：review 域 H2 往返（评审单＋意见 append-only）")
    void reviewRoundTrip() throws Exception {
        var service = new cn.hermitix.pmp.mgmt.ReviewService(reviewAdapter, reviewAdapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        service.open("RV-J", "DSN-J", cn.hermitix.pmp.mgmt.ReviewService.ReviewKind.DESIGN, "zhangqm");
        service.addComment("C-J", "RV-J", "lisi", "口径待确认");
        // 状态机单向链：OPEN→IN_REVIEW→REJECTED（直接驳回属非法跃迁）
        service.transition("RV-J", cn.hermitix.pmp.mgmt.ReviewService.ReviewStatus.IN_REVIEW);
        service.reject("RV-J");
        assertEquals(cn.hermitix.pmp.mgmt.ReviewService.ReviewStatus.REJECTED,
                reviewAdapter.findReview("RV-J").orElseThrow().status());
        assertEquals(1, reviewAdapter.comments("RV-J").size());
    }

    @Test
    @DisplayName("jpa 模式：release 域 H2 往返（检查单＋放行冻结）")
    void releaseRoundTrip() throws Exception {
        var service = new cn.hermitix.pmp.release.ReleaseService(releaseAdapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        service.create("REL-J", "v1.0.0", "test", "PRJ-J1");
        service.createSheet("REL-J", List.of("CK-1", "CK-2"));
        service.confirm("REL-J", "CK-1", cn.hermitix.pmp.release.ReleaseService.CheckStatus.PASSED, "zhangqm");
        service.confirm("REL-J", "CK-2", cn.hermitix.pmp.release.ReleaseService.CheckStatus.PASSED, "lisi");
        assertEquals(cn.hermitix.pmp.release.ReleaseService.ReleaseStatus.RELEASED,
                service.release("REL-J", "zhangqm").status());
        assertTrue(releaseAdapter.findSheet("REL-J").orElseThrow().allConfirmed());
        // projectCode 持久化回读（字段打通闭环——H2 落库后 round-trip）
        assertEquals("PRJ-J1",
                releaseAdapter.findRelease("REL-J").orElseThrow().projectCode());
        assertEquals(cn.hermitix.pmp.release.ReleaseService.ReleaseStatus.RELEASED,
                releaseAdapter.findRelease("REL-J").orElseThrow().status());
    }
}
