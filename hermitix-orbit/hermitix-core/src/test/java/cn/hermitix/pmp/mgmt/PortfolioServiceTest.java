package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.PortfolioService.Overview;
import cn.hermitix.pmp.mgmt.PortfolioService.RejectedException;
import cn.hermitix.pmp.org.OrganizationService.Project;
import cn.hermitix.pmp.org.OrganizationService.ProjectStatus;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PortfolioServiceTest {
    private PortfolioService service;

    @BeforeEach
    void setUp() {
        PortfolioService.ProjectPort projects = () -> List.of(
                new Project("PRJ-1", "ORG-1", "项目甲", "zhangqm", ProjectStatus.ACTIVE),
                new Project("PRJ-2", "ORG-1", "项目乙", "lisi", ProjectStatus.ACTIVE));
        PortfolioService.ApprovalCountPort approvals = code -> "PRJ-1".equals(code) ? 2 : 0;
        PortfolioService.RiskCountPort risks = code -> "PRJ-1".equals(code) ? 3 : 0;
        PortfolioService.ReleaseStatePort releaseState = code -> "RELEASED";
        service = new PortfolioService(projects, approvals, risks, releaseState);
    }

    @Test
    @DisplayName("正例：组合总览（阶段/待审批/开放风险/最近发布四列齐备）")
    void overviewColumns() {
        Overview overview = service.overview("zhangqm");
        assertEquals(1, overview.total());
        assertEquals(1, overview.rows().size());  // 恒等式 total=明细行数
        assertEquals("PRJ-1", overview.rows().get(0).projectCode());
        assertEquals(2, overview.rows().get(0).pendingApprovals());
        assertEquals(3, overview.rows().get(0).openRisks());
        assertEquals("RELEASED", overview.rows().get(0).lastReleaseState());
    }

    @Test
    @DisplayName("反例：无权限项目不出现且不进计数（lisi 的项目不在 zhangqm 视图）")
    void forbiddenExcluded() {
        Overview overview = service.overview("zhangqm");
        assertTrue(overview.rows().stream().noneMatch(r -> r.projectCode().equals("PRJ-2")));
        assertEquals(1, overview.total());  // 不进计数
        Overview lisiView = service.overview("lisi");
        assertTrue(lisiView.rows().stream().noneMatch(r -> r.projectCode().equals("PRJ-1")));
    }

    @Test
    @DisplayName("反例：无权限下钻统一 NOT_FOUND（禁存在性泄露）")
    void detailForbidden() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.projectDetail("zhangqm", "PRJ-2"));
        assertEquals(RejectedException.Reason.NOT_FOUND, failure.reason());
    }
}
