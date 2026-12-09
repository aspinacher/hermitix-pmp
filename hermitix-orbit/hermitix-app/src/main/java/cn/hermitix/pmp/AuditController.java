package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.AuditService;
import cn.hermitix.pmp.mgmt.AuditService.AuditEntry;
import cn.hermitix.pmp.mgmt.AuditService.RejectedException;
import cn.hermitix.pmp.mgmt.AuditService.Repository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 审计 API（QA-08 切片；FR-M03：留痕/查询/合法范围清理；审计与事件投递不混写）。
 */
@RestController
@RequestMapping("/api/v1/mgmt/audit")
public class AuditController {
    private final InMemoryAuditRepository repository = new InMemoryAuditRepository();
    private final AuditService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋FR-M03「支持按权限查询和按合法范围清理」）。 */
    private final AccessController accessController;

    public AuditController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<AuditService.Repository> jpaAudit) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入共享审计仓，缺省 memory（fallback 自持内存仓）
        AuditService.Repository jpa = jpaAudit.getIfAvailable();
        AuditService.Repository effective = jpa != null ? jpa : repository;
        this.service = new AuditService(effective);
    }

    static final class InMemoryAuditRepository implements Repository {
        private final List<AuditEntry> data = new java.util.ArrayList<>();

        @Override
        public List<AuditEntry> entries() {
            return List.copyOf(data);
        }

        @Override
        public void put(AuditEntry entry) {
            data.add(entry);
        }

        @Override
        public int purgeByObject(String objectType, String objectCode) {
            List<AuditEntry> keep = data.stream()
                    .filter(e -> !(e.objectType().equals(objectType)
                            && e.objectCode().equals(objectCode)))
                    .toList();
            int purged = data.size() - keep.size();
            data.clear();
            data.addAll(keep);
            return purged;
        }
    }

    public record RecordRequest(String objectType, String objectCode,
            String beforeValue, String afterValue) {
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径：审计属 L0 平台层治理数据（需求术语表），查询与清理**分权**——
     * 查询需 {@code audit:read}，清理需 {@code audit:purge}（高危不可逆动作独立授权）。
     * 无权限统一 403＋统一文案。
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

    /**
     * 留痕（操作者取会话用户——操作者身份由服务端定，禁客户端自报）。
     */
    @PostMapping
    public ResponseEntity<?> record(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) RecordRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        if (request == null || request.objectType() == null || request.objectCode() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        AuditEntry entry = service.record("A-" + System.nanoTime(), user,
                request.objectType(), request.objectCode(),
                request.beforeValue(), request.afterValue());
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "id", entry.id(), "operator", entry.operator()));
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestParam(value = "objectType", required = false) String objectType,
            @RequestParam(value = "objectCode", required = false) String objectCode) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M03「审计支持按权限查询」——审计含操作者/前后值等高敏数据，
        // 原实现任何登录用户可读全量，属越权）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "audit:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<AuditEntry> items = objectType != null && objectCode != null
                ? service.entriesFor(objectType, objectCode)
                : service.entries();
        List<Map<String, Object>> rows = items.stream().map(e -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", e.id());
            row.put("operator", e.operator());
            row.put("objectType", e.objectType());
            row.put("objectCode", e.objectCode());
            row.put("before", e.beforeValue());
            row.put("after", e.afterValue());
            return row;
        }).toList();
        // 空态语义：运行时 API 空列表＝正常业务态（200＋空数组）；
        // 409「数据未初始化」是门禁口径误用于运行时 API（2026-12-08 治理批口径修正，
        // 与审批中心待办、风险清单一致）。
        return ResponseEntity.ok(Map.of("items", rows, "total", rows.size()));
    }

    @PostMapping("/purge")
    public ResponseEntity<?> purge(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody RecordRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 高危操作独立授权（FR-M03「按合法范围清理」；清理审计属不可逆动作）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "audit:purge");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            int purged = service.purge(request.objectType(), request.objectCode());
            return ResponseEntity.ok(Map.of("purged", purged));
        } catch (RejectedException failure) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", failure.getMessage()));
        }
    }
}
