/**
 * routes.tsx —— 路由壳与受保护入口（FR-M01 / AUTH-01 切片）。
 *
 * 口径：
 *   - 受保护入口一律 fail-closed：无有效会话不渲染业务内容，直接落登录页
 *     （禁「先渲染再补校验」的闪屏与数据泄露窗口）。
 *   - 会话自检中（checking）不渲染受保护内容，也不跳登录页——否则刷新时会被
 *     误踢到登录页（把「尚未确认」当「未登录」）。
 *   - 登录成功后回到来源路由（redirect 参数），无来源则落首页。
 *
 * 结构纪律（2026-12-08 治理批修正）：**路由树恒定渲染**，鉴权判定放在受保护路由的
 * 包装组件内。早期实现把 <Navigate> 直接 return 在 <Routes> 之外——导航到 /login 后
 * 组件重渲染，redirect 又取当前路径 /login，形成无限重定向循环（URL 持续增长、
 * 页面永不渲染）。禁再把重定向放在路由树之外。
 */

import { Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { useAuth, type AuthStatus } from '../auth/AuthProvider';
import ApprovalsPage from '../pages/ApprovalsPage';
import MembersPage from '../pages/MembersPage';
import MyPermissionsPage from '../pages/MyPermissionsPage';
import PortfolioPage from '../pages/PortfolioPage';
import ProjectsPage from '../pages/ProjectsPage';
import DefectsPage from '../pages/DefectsPage';
import CasesPage from '../pages/CasesPage';
import TestPlansPage from '../pages/TestPlansPage';
import AutomationSpecsPage from '../pages/AutomationSpecsPage';
import ReleaseOrdersPage from '../pages/ReleaseOrdersPage';
import AuditPage from '../pages/AuditPage';
import CharterPage from '../pages/CharterPage';
import RequirementsPage from '../pages/RequirementsPage';
import DesignReviewsPage from '../pages/DesignReviewsPage';
import RisksPage from '../pages/RisksPage';
import DataRowsPage from '../pages/DataRowsPage';
import ArtifactsPage from '../pages/ArtifactsPage';
import OpsEventsPage from '../pages/OpsEventsPage';
import ChaosRunsPage from '../pages/ChaosRunsPage';
import KnowledgeDocsPage from '../pages/KnowledgeDocsPage';
import NotificationsPage from '../pages/NotificationsPage';
import IterationProgressPage from '../pages/IterationProgressPage';
import RecommendationsPage from '../pages/RecommendationsPage';
import UiRunsPage from '../pages/UiRunsPage';
import SecurityRunsPage from '../pages/SecurityRunsPage';
import DeliveryCountsPage from '../pages/DeliveryCountsPage';
import TraceMatrixPage from '../pages/TraceMatrixPage';
import AccessPoliciesPage from '../pages/AccessPoliciesPage';
import LayoutViewPage from '../pages/LayoutViewPage';
import StubRulesPage from '../pages/StubRulesPage';
import GlobalSearchPage from '../pages/GlobalSearchPage';
import MilestonesPage from '../pages/MilestonesPage';
import BrokenLinksPage from '../pages/BrokenLinksPage';
import TraceCommentsPage from '../pages/TraceCommentsPage';
import ReviewCommentsPage from '../pages/ReviewCommentsPage';
import CaseVersionsPage from '../pages/CaseVersionsPage';
import CaseExecutionsPage from '../pages/CaseExecutionsPage';
import CaseDiffPage from '../pages/CaseDiffPage';
import PlanProgressPage from '../pages/PlanProgressPage';
import StakeholdersPage from '../pages/StakeholdersPage';
import ImpactPage from '../pages/ImpactPage';
import AutomationRunsPage from '../pages/AutomationRunsPage';
import PerfRunsPage from '../pages/PerfRunsPage';
import CaseReviewPage from '../pages/CaseReviewPage';
import MeetingMinutesPage from '../pages/MeetingMinutesPage';
import PolicyHitsPage from '../pages/PolicyHitsPage';
import IntegrationKeysPage from '../pages/IntegrationKeysPage';
import DefectSubmitPage from '../pages/DefectSubmitPage';
import CharterCreatePage from '../pages/CharterCreatePage';
import RequirementCreatePage from '../pages/RequirementCreatePage';
import MilestoneCreatePage from '../pages/MilestoneCreatePage';
import CaseCreatePage from '../pages/CaseCreatePage';
import RiskRegisterPage from '../pages/RiskRegisterPage';
import ChaosCreatePage from '../pages/ChaosCreatePage';
import ChaosRunStartPage from '../pages/ChaosRunStartPage';
import DataScriptCreatePage from '../pages/DataScriptCreatePage';
import DataPoolEntryPage from '../pages/DataPoolEntryPage';
import DataPoolClaimPage from '../pages/DataPoolClaimPage';
import DataPoolReleasePage from '../pages/DataPoolReleasePage';
import SchedulerNodePage from '../pages/SchedulerNodePage';
import SchedulerHeartbeatPage from '../pages/SchedulerHeartbeatPage';
import SchedulerClaimPage from '../pages/SchedulerClaimPage';
import SchedulerReportPage from '../pages/SchedulerReportPage';
import SchedulerOffsetPage from '../pages/SchedulerOffsetPage';
import SchedulerSamplePage from '../pages/SchedulerSamplePage';
import ReleaseOrderCreatePage from '../pages/ReleaseOrderCreatePage';
import ReleaseSheetAttachPage from '../pages/ReleaseSheetAttachPage';
import ReleaseCheckConfirmPage from '../pages/ReleaseCheckConfirmPage';
import ReleaseExecutePage from '../pages/ReleaseExecutePage';
import AcceptanceOpenPage from '../pages/AcceptanceOpenPage';
import AcceptanceSignPage from '../pages/AcceptanceSignPage';
import AcceptanceReopenPage from '../pages/AcceptanceReopenPage';
import AcceptanceCompletePage from '../pages/AcceptanceCompletePage';
import ReleaseRetroPage from '../pages/ReleaseRetroPage';
import NotificationReadPage from '../pages/NotificationReadPage';
import DeliveryReadPage from '../pages/DeliveryReadPage';
import PolicyDefinePage from '../pages/PolicyDefinePage';
import StubRuleAddPage from '../pages/StubRuleAddPage';
import AutomationSpecPage from '../pages/AutomationSpecPage';
import PerfScriptPage from '../pages/PerfScriptPage';
import PerfScenarioPage from '../pages/PerfScenarioPage';
import StubControlPage from '../pages/StubControlPage';
import KnowledgeCreatePage from '../pages/KnowledgeCreatePage';
import MonitorRecordPage from '../pages/MonitorRecordPage';
import KnowledgeItemPage from '../pages/KnowledgeItemPage';
import PerfReportPage from '../pages/PerfReportPage';
import RequirementTransitionPage from '../pages/RequirementTransitionPage';
import CharterTransitionPage from '../pages/CharterTransitionPage';
import StakeholderRefPage from '../pages/StakeholderRefPage';
import KnowledgeSharePage from '../pages/KnowledgeSharePage';
import StakeholderRemovePage from '../pages/StakeholderRemovePage';
import CharterAttachPage from '../pages/CharterAttachPage';
import WorkHourLogPage from '../pages/WorkHourLogPage';
import StickyCreatePage from '../pages/StickyCreatePage';
import StickyPinPage from '../pages/StickyPinPage';
import WorkReportPage from '../pages/WorkReportPage';
import IterationCreatePage from '../pages/IterationCreatePage';
import BoardImportPage from '../pages/BoardImportPage';
import AutomationRunCreatePage from '../pages/AutomationRunCreatePage';
import AutomationToDefectPage from '../pages/AutomationToDefectPage';
import UiTestRunCreatePage from '../pages/UiTestRunCreatePage';
import UiTestCaseSavePage from '../pages/UiTestCaseSavePage';
import UiVisualPage from '../pages/UiVisualPage';
import SecurityRunCreatePage from '../pages/SecurityRunCreatePage';
import ApprovalDecidePage from '../pages/ApprovalDecidePage';
import TestCaseCreatePage from '../pages/TestCaseCreatePage';
import CaseStepCreatePage from '../pages/CaseStepCreatePage';
import CaseExecutionPage from '../pages/CaseExecutionPage';
import CaseDeletePage from '../pages/CaseDeletePage';
import CaseReviewDecidePage from '../pages/CaseReviewDecidePage';
import CaseReviewImportPage from '../pages/CaseReviewImportPage';
import ReviewCreatePage from '../pages/ReviewCreatePage';
import ReviewTransitionPage from '../pages/ReviewTransitionPage';
import ReviewDecidePage from '../pages/ReviewDecidePage';
import ReviewCommentPage from '../pages/ReviewCommentPage';
import DefectTransitionPage from '../pages/DefectTransitionPage';
import DefectClosePage from '../pages/DefectClosePage';
import DefectEvidencePage from '../pages/DefectEvidencePage';
import DefectFromCasePage from '../pages/DefectFromCasePage';
import TestPlanCreatePage from '../pages/TestPlanCreatePage';
import TestPlanTransitionPage from '../pages/TestPlanTransitionPage';
import TestPlanLinkCasePage from '../pages/TestPlanLinkCasePage';
import TestPlanExecutionPage from '../pages/TestPlanExecutionPage';
import TestPlanCompletePage from '../pages/TestPlanCompletePage';
import LoginPage from '../pages/LoginPage';
import WorkspacePage from '../pages/WorkspacePage';

/** 受保护路由包装：未认证落登录页（带来源回跳）；自检中显示等待态 */
function RequireAuth({ status, children }: { status: AuthStatus; children: React.ReactNode }) {
  const location = useLocation();

  if (status === 'checking') {
    return <main className="session-checking">正在校验会话…</main>;
  }
  if (status === 'anonymous') {
    const redirect = `${location.pathname}${location.search}`;
    return <Navigate to={`/login?redirect=${encodeURIComponent(redirect)}`} replace />;
  }
  return <>{children}</>;
}

export default function AppRoutes(): React.JSX.Element {
  const { status } = useAuth();

  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route
        path="/approvals"
        element={
          <RequireAuth status={status}>
            <ApprovalsPage />
          </RequireAuth>
        }
      />
      <Route
        path="/settings/my-permissions"
        element={
          <RequireAuth status={status}>
            <MyPermissionsPage />
          </RequireAuth>
        }
      />
      <Route
        path="/projects/members"
        element={
          <RequireAuth status={status}>
            <MembersPage />
          </RequireAuth>
        }
      />
      <Route
        path="/projects"
        element={
          <RequireAuth status={status}>
            <ProjectsPage />
          </RequireAuth>
        }
      />
      <Route
        path="/testing/plans/complete"
        element={
          <RequireAuth status={status}>
            <TestPlanCompletePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/plans/execution"
        element={
          <RequireAuth status={status}>
            <TestPlanExecutionPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/plans/link-case"
        element={
          <RequireAuth status={status}>
            <TestPlanLinkCasePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/plans/transition"
        element={
          <RequireAuth status={status}>
            <TestPlanTransitionPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/plans/create"
        element={
          <RequireAuth status={status}>
            <TestPlanCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/defects/from-case"
        element={
          <RequireAuth status={status}>
            <DefectFromCasePage />
          </RequireAuth>
        }
      />

      <Route
        path="/defects/evidence"
        element={
          <RequireAuth status={status}>
            <DefectEvidencePage />
          </RequireAuth>
        }
      />

      <Route
        path="/defects/close"
        element={
          <RequireAuth status={status}>
            <DefectClosePage />
          </RequireAuth>
        }
      />

      <Route
        path="/defects/transition"
        element={
          <RequireAuth status={status}>
            <DefectTransitionPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/reviews/comment-write"
        element={
          <RequireAuth status={status}>
            <ReviewCommentPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/reviews/decide"
        element={
          <RequireAuth status={status}>
            <ReviewDecidePage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/reviews/transition"
        element={
          <RequireAuth status={status}>
            <ReviewTransitionPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/reviews/create"
        element={
          <RequireAuth status={status}>
            <ReviewCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/case-reviews/import"
        element={
          <RequireAuth status={status}>
            <CaseReviewImportPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/case-reviews/decide"
        element={
          <RequireAuth status={status}>
            <CaseReviewDecidePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/cases/delete"
        element={
          <RequireAuth status={status}>
            <CaseDeletePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/cases/execution"
        element={
          <RequireAuth status={status}>
            <CaseExecutionPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/cases/version-create"
        element={
          <RequireAuth status={status}>
            <CaseStepCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/cases/create"
        element={
          <RequireAuth status={status}>
            <TestCaseCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/approvals/decide"
        element={
          <RequireAuth status={status}>
            <ApprovalDecidePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/security/run-create"
        element={
          <RequireAuth status={status}>
            <SecurityRunCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/ui/visual"
        element={
          <RequireAuth status={status}>
            <UiVisualPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/ui/case-save"
        element={
          <RequireAuth status={status}>
            <UiTestCaseSavePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/ui/run-create"
        element={
          <RequireAuth status={status}>
            <UiTestRunCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/automation/to-defect"
        element={
          <RequireAuth status={status}>
            <AutomationToDefectPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/automation/runs-create"
        element={
          <RequireAuth status={status}>
            <AutomationRunCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/collab/board"
        element={
          <RequireAuth status={status}>
            <BoardImportPage />
          </RequireAuth>
        }
      />

      <Route
        path="/collab/iterations"
        element={
          <RequireAuth status={status}>
            <IterationCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/collab/reports"
        element={
          <RequireAuth status={status}>
            <WorkReportPage />
          </RequireAuth>
        }
      />

      <Route
        path="/collab/sticky-pin"
        element={
          <RequireAuth status={status}>
            <StickyPinPage />
          </RequireAuth>
        }
      />

      <Route
        path="/collab/stickies"
        element={
          <RequireAuth status={status}>
            <StickyCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/collab/work-hours"
        element={
          <RequireAuth status={status}>
            <WorkHourLogPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/charters/attach"
        element={
          <RequireAuth status={status}>
            <CharterAttachPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/stakeholders/remove"
        element={
          <RequireAuth status={status}>
            <StakeholderRemovePage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/knowledge/share"
        element={
          <RequireAuth status={status}>
            <KnowledgeSharePage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/stakeholders/ref"
        element={
          <RequireAuth status={status}>
            <StakeholderRefPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/charters/transition"
        element={
          <RequireAuth status={status}>
            <CharterTransitionPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/requirements/transition"
        element={
          <RequireAuth status={status}>
            <RequirementTransitionPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/perf/reports"
        element={
          <RequireAuth status={status}>
            <PerfReportPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/knowledge/items"
        element={
          <RequireAuth status={status}>
            <KnowledgeItemPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/perf/monitors"
        element={
          <RequireAuth status={status}>
            <MonitorRecordPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/knowledge/create"
        element={
          <RequireAuth status={status}>
            <KnowledgeCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/stubs/control"
        element={
          <RequireAuth status={status}>
            <StubControlPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/perf/scenarios"
        element={
          <RequireAuth status={status}>
            <PerfScenarioPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/perf/scripts"
        element={
          <RequireAuth status={status}>
            <PerfScriptPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/automation/specs"
        element={
          <RequireAuth status={status}>
            <AutomationSpecPage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/stubs/rules"
        element={
          <RequireAuth status={status}>
            <StubRuleAddPage />
          </RequireAuth>
        }
      />

      <Route
        path="/access/policies/define"
        element={
          <RequireAuth status={status}>
            <PolicyDefinePage />
          </RequireAuth>
        }
      />

      <Route
        path="/delivery/read"
        element={
          <RequireAuth status={status}>
            <DeliveryReadPage />
          </RequireAuth>
        }
      />

      <Route
        path="/notifications/read"
        element={
          <RequireAuth status={status}>
            <NotificationReadPage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/retro"
        element={
          <RequireAuth status={status}>
            <ReleaseRetroPage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/acceptances/complete"
        element={
          <RequireAuth status={status}>
            <AcceptanceCompletePage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/acceptances/reopen"
        element={
          <RequireAuth status={status}>
            <AcceptanceReopenPage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/acceptances/sign"
        element={
          <RequireAuth status={status}>
            <AcceptanceSignPage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/acceptances/open"
        element={
          <RequireAuth status={status}>
            <AcceptanceOpenPage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/execute"
        element={
          <RequireAuth status={status}>
            <ReleaseExecutePage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/checks/confirm"
        element={
          <RequireAuth status={status}>
            <ReleaseCheckConfirmPage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/sheets/attach"
        element={
          <RequireAuth status={status}>
            <ReleaseSheetAttachPage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/orders/create"
        element={
          <RequireAuth status={status}>
            <ReleaseOrderCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/scheduler/sample"
        element={
          <RequireAuth status={status}>
            <SchedulerSamplePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/scheduler/offset"
        element={
          <RequireAuth status={status}>
            <SchedulerOffsetPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/scheduler/report"
        element={
          <RequireAuth status={status}>
            <SchedulerReportPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/scheduler/claim"
        element={
          <RequireAuth status={status}>
            <SchedulerClaimPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/scheduler/heartbeat"
        element={
          <RequireAuth status={status}>
            <SchedulerHeartbeatPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/scheduler/node-register"
        element={
          <RequireAuth status={status}>
            <SchedulerNodePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/data-pools/release"
        element={
          <RequireAuth status={status}>
            <DataPoolReleasePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/data-pools/claim"
        element={
          <RequireAuth status={status}>
            <DataPoolClaimPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/data-pools/entry"
        element={
          <RequireAuth status={status}>
            <DataPoolEntryPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/data-scripts/create"
        element={
          <RequireAuth status={status}>
            <DataScriptCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/chaos/run-start"
        element={
          <RequireAuth status={status}>
            <ChaosRunStartPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/chaos/create"
        element={
          <RequireAuth status={status}>
            <ChaosCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/risks/register"
        element={
          <RequireAuth status={status}>
            <RiskRegisterPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/cases/create"
        element={
          <RequireAuth status={status}>
            <CaseCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/milestones/create"
        element={
          <RequireAuth status={status}>
            <MilestoneCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/requirements/create"
        element={
          <RequireAuth status={status}>
            <RequirementCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/charters/create"
        element={
          <RequireAuth status={status}>
            <CharterCreatePage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/defects/submit"
        element={
          <RequireAuth status={status}>
            <DefectSubmitPage />
          </RequireAuth>
        }
      />

      <Route
        path="/integration/keys"
        element={
          <RequireAuth status={status}>
            <IntegrationKeysPage />
          </RequireAuth>
        }
      />

      <Route
        path="/access/policies/hits"
        element={
          <RequireAuth status={status}>
            <PolicyHitsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/collab/minutes"
        element={
          <RequireAuth status={status}>
            <MeetingMinutesPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/cases/review"
        element={
          <RequireAuth status={status}>
            <CaseReviewPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/perf/runs"
        element={
          <RequireAuth status={status}>
            <PerfRunsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/automation/runs"
        element={
          <RequireAuth status={status}>
            <AutomationRunsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/trace/impact"
        element={
          <RequireAuth status={status}>
            <ImpactPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/charters/stakeholders"
        element={
          <RequireAuth status={status}>
            <StakeholdersPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/plans/progress"
        element={
          <RequireAuth status={status}>
            <PlanProgressPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/cases/diff"
        element={
          <RequireAuth status={status}>
            <CaseDiffPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/cases/executions"
        element={
          <RequireAuth status={status}>
            <CaseExecutionsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/cases/versions"
        element={
          <RequireAuth status={status}>
            <CaseVersionsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/reviews/comments"
        element={
          <RequireAuth status={status}>
            <ReviewCommentsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/trace/comments"
        element={
          <RequireAuth status={status}>
            <TraceCommentsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/trace/broken-links"
        element={
          <RequireAuth status={status}>
            <BrokenLinksPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/charters/milestones"
        element={
          <RequireAuth status={status}>
            <MilestonesPage />
          </RequireAuth>
        }
      />

      <Route
        path="/search"
        element={
          <RequireAuth status={status}>
            <GlobalSearchPage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/stubs/rules"
        element={
          <RequireAuth status={status}>
            <StubRulesPage />
          </RequireAuth>
        }
      />

      <Route
        path="/access/layout/view"
        element={
          <RequireAuth status={status}>
            <LayoutViewPage />
          </RequireAuth>
        }
      />

      <Route
        path="/access/policies"
        element={
          <RequireAuth status={status}>
            <AccessPoliciesPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/trace/matrix"
        element={
          <RequireAuth status={status}>
            <TraceMatrixPage />
          </RequireAuth>
        }
      />

      <Route
        path="/settings/delivery"
        element={
          <RequireAuth status={status}>
            <DeliveryCountsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/security/runs"
        element={
          <RequireAuth status={status}>
            <SecurityRunsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/ui/runs"
        element={
          <RequireAuth status={status}>
            <UiRunsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/recommendations"
        element={
          <RequireAuth status={status}>
            <RecommendationsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/collab/iterations/progress"
        element={
          <RequireAuth status={status}>
            <IterationProgressPage />
          </RequireAuth>
        }
      />

      <Route
        path="/settings/notifications"
        element={
          <RequireAuth status={status}>
            <NotificationsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/knowledge/docs"
        element={
          <RequireAuth status={status}>
            <KnowledgeDocsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/chaos/scenarios/CS-1/runs"
        element={
          <RequireAuth status={status}>
            <ChaosRunsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/ops/incidents"
        element={
          <RequireAuth status={status}>
            <OpsEventsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/release/artifacts"
        element={
          <RequireAuth status={status}>
            <ArtifactsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/data-rows"
        element={
          <RequireAuth status={status}>
            <DataRowsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/risks"
        element={
          <RequireAuth status={status}>
            <RisksPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/design-reviews"
        element={
          <RequireAuth status={status}>
            <DesignReviewsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/requirements"
        element={
          <RequireAuth status={status}>
            <RequirementsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/mgmt/charters"
        element={
          <RequireAuth status={status}>
            <CharterPage />
          </RequireAuth>
        }
      />

      <Route
        path="/settings/audit"
        element={
          <RequireAuth status={status}>
            <AuditPage />
          </RequireAuth>
        }
      />

      <Route
        path="/releases"
        element={
          <RequireAuth status={status}>
            <ReleaseOrdersPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/automation"
        element={
          <RequireAuth status={status}>
            <AutomationSpecsPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/plans"
        element={
          <RequireAuth status={status}>
            <TestPlansPage />
          </RequireAuth>
        }
      />

      <Route
        path="/testing/cases"
        element={
          <RequireAuth status={status}>
            <CasesPage />
          </RequireAuth>
        }
      />

      <Route
        path="/defects"
        element={
          <RequireAuth status={status}>
            <DefectsPage />
          </RequireAuth>
        }
      />
      <Route
        path="/portfolio"
        element={
          <RequireAuth status={status}>
            <PortfolioPage />
          </RequireAuth>
        }
      />
      <Route
        path="/w/home"
        element={
          <RequireAuth status={status}>
            <WorkspacePage />
          </RequireAuth>
        }
      />
      <Route path="*" element={<Navigate to="/w/home" replace />} />
    </Routes>
  );
}
