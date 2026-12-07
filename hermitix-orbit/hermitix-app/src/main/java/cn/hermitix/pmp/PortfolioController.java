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

    public PortfolioController(AuthController authController, OrgController orgController,
            RiskController riskController, ReleaseController releaseController) {
        this.authController = authController;
        // 只读消费：org 域项目真源（跨域同源口径）
        // 风险计数＋发布状态端口接线（QA-31：3 端口闭合 2/3——审批端口待 CR→基线两层穿透）
        this.service = new PortfolioService(
                () -> java.util.List.copyOf(orgController.orgRepository().projects()),
                code -> 0,  // P2 后接审批中心计数（需 CR→基线→项目两层穿透）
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
