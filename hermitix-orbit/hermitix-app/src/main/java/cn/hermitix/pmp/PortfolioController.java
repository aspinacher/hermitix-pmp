package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.PortfolioService;
import cn.hermitix.pmp.mgmt.PortfolioService.Overview;
import cn.hermitix.pmp.mgmt.PortfolioService.RejectedException;
import cn.hermitix.pmp.org.OrganizationService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 项目组合总览 API（QA-18 切片；FR-M27：只读投影＋逐项目鉴权）。
 */
@RestController
@RequestMapping("/api/v1/mgmt/portfolio")
public class PortfolioController {
    private final PortfolioService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧）。 */
    private final AccessController accessController;

    public PortfolioController(AuthController authController, AccessController accessController, OrgController orgController,
            RiskController riskController, ReleaseController releaseController,
            MgmtController mgmtController) {
        this.authController = authController;
        this.accessController = accessController;
        // 只读消费：org 域项目真源（跨域同源口径）
        // 三端口全接线（QA-32：审批=CR 经基线反查 projectCode＋RELEASE DRAFT 经发布真源反查）
        this.service = new PortfolioService(
                () -> java.util.List.copyOf(orgController.orgRepository().projects()),
                code -> {
                    // CR：FILED 状态经 baselineCode→基线 projectCode 反查
                    long crCount = mgmtController.mgmtRepository().changeRequests().stream()
                            .filter(c -> "FILED".equals(c.status()))
                            .filter(c -> mgmtController.mgmtRepository().findBaseline(c.baselineCode())
                                    .map(b -> code.equals(b.projectCode())).orElse(false))
                            .count();
                    // RELEASE：DRAFT 状态经 order.projectCode 反查
                    long relCount = releaseController.releaseRepository().releases().stream()
                            .filter(o -> code.equals(o.projectCode())
                                    && o.status() == cn.hermitix.pmp.release.ReleaseService.ReleaseStatus.DRAFT)
                            .count();
                    return (int) (crCount + relCount);
                },
                code -> (int) riskController.riskRepository().risks().stream()
                        .filter(r -> r.projectCode() != null && r.projectCode().equals(code)
                                && !"ARCHIVED".equals(r.state()))
                        .count(),
                code -> releaseController.releaseRepository().releases().stream()
                        .filter(o -> code.equals(o.projectCode())
                                && o.status() == cn.hermitix.pmp.release.ReleaseService.ReleaseStatus.RELEASED)
                        .map(o -> "RELEASED")
                        .findFirst()
                        .orElse("NONE"));
    }

    /**
     * 解析会话用户（其余控制器同款辅助；无会话返回 null）。
     */
    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>FR-M02 接口侧＋FR-M27 组合总览（只读投影，领域层已按用户逐项目过滤）：查看需 portfolio:read。无权限统一 403＋统一文案。
     */
    private ResponseEntity<?> forbiddenIfNoPermission(String user, String permissionCode) {
        if (accessController.decide(user, permissionCode).allowed()) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", "无权限执行该操作"));
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    @GetMapping
    public ResponseEntity<?> overview(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M27 组合总览（只读投影，领域层已按用户逐项目过滤）：查看需 portfolio:read。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "portfolio:read");
        if (forbidden != null) {
            return forbidden;
        }
        Overview overview = service.overview(user);
        List<Map<String, Object>> rows = overview.rows().stream().map(r -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("projectCode", r.projectCode());
            row.put("stage", r.stage());
            row.put("pendingApprovals", r.pendingApprovals());
            row.put("openRisks", r.openRisks());
            row.put("lastReleaseState", r.lastReleaseState());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("owner", overview.owner(), "items", rows,
                "total", overview.total()));
    }

    @GetMapping("/{projectCode}")
    public ResponseEntity<?> detail(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("projectCode") String projectCode) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M27 组合总览（只读投影，领域层已按用户逐项目过滤）：查看需 portfolio:read。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "portfolio:read");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            PortfolioService.PortfolioRow row = service.projectDetail(user, projectCode)
                    .orElseThrow(() -> new RejectedException(
                            RejectedException.Reason.NOT_FOUND));
            return ResponseEntity.ok(Map.of("projectCode", row.projectCode(),
                    "stage", row.stage(), "pendingApprovals", row.pendingApprovals(),
                    "openRisks", row.openRisks(), "lastReleaseState", row.lastReleaseState()));
        } catch (RejectedException failure) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
    }
}
