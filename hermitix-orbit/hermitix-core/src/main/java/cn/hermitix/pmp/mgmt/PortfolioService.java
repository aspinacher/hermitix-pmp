package cn.hermitix.pmp.mgmt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 项目组合总览（QA-18 切片；FR-M27「只读投影向项目主管提供组合总览：所处阶段、
 * 待审批数、开放风险数与最近发布状态，逐项目鉴权」——横切新增）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>汇总只读（**零写端口**——服务构造只收只读端口，编译期保证不写业务表）；</li>
 *   <li>无权限项目不出现且不进计数（{@link #overview}：先鉴权过滤再计数——
       FORBIDDEN_PROJECT 排除项不进 total）；</li>
 *   <li>组合计数与逐项目明细一致（{@link Overview.total}＝明细行数恒等式，服务端实算）。</li>
 * </ul>
 */
public final class PortfolioService {
    /** 组合行（单项目投影）。 */
    public record PortfolioRow(String projectCode, String stage, int pendingApprovals,
            int openRisks, String lastReleaseState) {
    }

    /** 组合总览（total=明细行数恒等式）。 */
    public record Overview(String owner, List<PortfolioRow> rows, int total) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, FORBIDDEN_PROJECT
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

    /** 项目只读端口（org 域同源）。 */
    public interface ProjectPort {
        List<cn.hermitix.pmp.org.OrganizationService.Project> projects();
    }

    /** 待审批只读端口（FR-M28 审批中心同源）。 */
    public interface ApprovalCountPort {
        int pendingCount(String projectCode);
    }

    /** 开放风险只读端口（QA-17 风险域同源）。 */
    public interface RiskCountPort {
        int openRiskCount(String projectCode);
    }

    /** 最近发布只读端口（QA-04 发布域同源）。 */
    public interface ReleaseStatePort {
        String lastReleaseState(String projectCode);
    }

    private final ProjectPort projects;
    private final ApprovalCountPort approvals;
    private final RiskCountPort risks;
    private final ReleaseStatePort releaseState;

    public PortfolioService(ProjectPort projects, ApprovalCountPort approvals,
            RiskCountPort risks, ReleaseStatePort releaseState) {
        this.projects = projects;
        this.approvals = approvals;
        this.risks = risks;
        this.releaseState = releaseState;
    }
    /**
     * 组合总览（反例：无权限项目不出现且不进计数——先鉴权过滤再计数；
       total=明细行数恒等式）。
     *
     * <p>鉴权口径：owner 匹配项目 owner（项目主管只看所辖项目）。
     */
    public Overview overview(String owner) {
        List<PortfolioRow> rows = new ArrayList<>();
        for (cn.hermitix.pmp.org.OrganizationService.Project project : projects.projects()) {
            // 逐项目鉴权：非所辖项目不出现且不进计数
            if (!owner.equals(project.owner())) {
                continue;
            }
            rows.add(new PortfolioRow(project.code(), project.status().label(),
                    approvals.pendingCount(project.code()),
                    risks.openRiskCount(project.code()),
                    releaseState.lastReleaseState(project.code())));
        }
        // 恒等式：total=明细行数（服务端实算，禁两端各算）
        return new Overview(owner, List.copyOf(rows), rows.size());
    }

    /** 单项目明细（鉴权后可下钻——投影只读同源）。 */
    public Optional<PortfolioRow> projectDetail(String owner, String projectCode)
            throws RejectedException {
        for (PortfolioRow row : overview(owner).rows()) {
            if (row.projectCode().equals(projectCode)) {
                return Optional.of(row);
            }
        }
        // 无权限或不存在：统一 NOT_FOUND（禁存在性泄露）
        throw new RejectedException(RejectedException.Reason.NOT_FOUND);
    }
}
