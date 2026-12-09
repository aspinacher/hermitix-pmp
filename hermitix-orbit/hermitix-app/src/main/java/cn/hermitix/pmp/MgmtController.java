package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.RequirementBaselineService;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.BaselineSnapshot;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.ChangeRequest;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.DesignBaseline;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.DesignBaselineStatus;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RejectedException;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RejectedException.Reason;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.Repository;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.Requirement;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RequirementLevel;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RequirementStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 需求与设计 API（MGMT-01 切片；契约与原型 m06-04/06/08 对齐）。
 *
 * <ul>
 *   <li>GET  /api/v1/mgmt/requirements —— 需求列表；</li>
 *   <li>POST /api/v1/mgmt/requirements —— 新建需求；</li>
 *   <li>POST /api/v1/mgmt/requirements/{code}/transitions —— 状态流转；</li>
 *   <li>POST /api/v1/mgmt/baselines —— 创建基线（快照冻结只读）；</li>
 *   <li>POST /api/v1/mgmt/baselines/{code}/change-requests —— 变更单（基线后变更唯一入口）；</li>
 *   <li>POST /api/v1/mgmt/design-baselines —— 设计基线提交；
 *       POST /api/v1/mgmt/design-baselines/{code}/reviews —— 审核。</li>
 * </ul>
 *
 * <p>反例口径：非法跃迁/被引用禁删/已基线禁改一律按领域 Reason 映射
 * 409 同款（禁区分细节）；无会话 401（禁匿名探测）。
 */
@RestController
@RequestMapping("/api/v1/mgmt")
public class MgmtController {
    private final InMemoryMgmtRepository memoryRepository = new InMemoryMgmtRepository();
    private final RequirementBaselineService.Repository repository;
    private final RequirementBaselineService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋FR-M06 需求与设计）。 */
    private final AccessController accessController;

    public MgmtController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<RequirementBaselineService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        RequirementBaselineService.Repository jpa = jpaRepo.getIfAvailable();
        this.repository = jpa != null ? jpa : memoryRepository;
        this.service = new RequirementBaselineService(this.repository);
        if (jpa == null) {
            this.memoryRepository.seedDemo();
        }
    }

    /**
     * 生效仓访问口（跨域只读消费同源用）——返回**服务实际使用的仓**（jpa 开启时为持久化仓，
     * 缺省为内存仓），不是私内存仓。
     *
     * <p>2026-12-08 治理批修正：原实现返回私内存仓，与服务所用 {@code repository} 是两份存储——
     * jpa 模式下跨域消费者读到的是空私仓（同源承诺落空）。禁再以私仓充当真源。
     */
    RequirementBaselineService.Repository mgmtRepository() {
        return repository;
    }

static final class InMemoryMgmtRepository implements Repository {
        private final Map<String, Requirement> reqs = new LinkedHashMap<>();
        private final Map<String, BaselineSnapshot> baselines = new LinkedHashMap<>();
        private final List<ChangeRequest> crs = new ArrayList<>();
        private final Map<String, DesignBaseline> dsns = new LinkedHashMap<>();

        @Override
        public List<Requirement> requirements() {
            return List.copyOf(reqs.values());
        }

        @Override
        public Optional<Requirement> findRequirement(String code) {
            return Optional.ofNullable(reqs.get(code));
        }

        @Override
        public void putRequirement(Requirement requirement) {
            reqs.put(requirement.code(), requirement);
        }

        @Override
        public List<BaselineSnapshot> baselines() {
            return List.copyOf(baselines.values());
        }

        @Override
        public Optional<BaselineSnapshot> findBaseline(String code) {
            return Optional.ofNullable(baselines.get(code));
        }

        @Override
        public void putBaseline(BaselineSnapshot snapshot) {
            baselines.put(snapshot.baselineCode(), snapshot);
        }

        @Override
        public List<ChangeRequest> changeRequests() {
            return List.copyOf(crs);
        }

        @Override
        public void putChangeRequest(ChangeRequest request) {
            // 按 id 覆盖（与 JPA 仓 save 语义一致——变更单是单实体；
            // 原实现纯追加导致同一 id 多条，findFirst 仍返回旧记录，
            // 审批动作写入的状态被旧记录遮蔽（2026-12-08 治理批口径统一）。
            crs.removeIf(c -> c.id().equals(request.id()));
            crs.add(request);
        }

        @Override
        public List<DesignBaseline> designBaselines() {
            return List.copyOf(dsns.values());
        }

        @Override
        public Optional<DesignBaseline> findDesignBaseline(String code) {
            return Optional.ofNullable(dsns.get(code));
        }

        @Override
        public void putDesignBaseline(DesignBaseline baseline) {
            dsns.put(baseline.code(), baseline);
        }

        /** 幂等种子（空库时；FR-M06 演示条目）。 */
        void seedDemo() {
            if (!reqs.isEmpty()) {
                return;
            }
            Instant seedFrom = Instant.EPOCH;  // 自始有效（时效型种子禁插值当前时刻）
            reqs.put("FR-M06", new Requirement("FR-M06", "需求与设计", RequirementLevel.P1,
                    RequirementStatus.REVIEWING, "zhangqm", seedFrom, java.util.Set.of()));
            reqs.put("FR-M07", new Requirement("FR-M07", "发布与验收", RequirementLevel.P2,
                    RequirementStatus.DRAFT, "lisi", seedFrom, java.util.Set.of()));
        }
    }

    public record CreateRequirementRequest(String code, String title, String level,
            String proposer) {
    }

    public record TransitionRequest(String target) {
    }

    public record CreateBaselineRequest(String baselineCode, String domain,
            String projectCode, List<String> itemCodes) {
    }

    public record ChangeRequestBody(String reason) {
    }

    public record DesignBaselineRequest(String code, String designRef) {
    }

    public record ReviewRequest(boolean approve, String rejectReason) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（FR-M06 需求与设计）：查看需求与基线需 {@code requirement:read}；需求维护／流转／建基线／
     * 基线后变更留痕／提交设计基线需 {@code requirement:write}；**设计评审需 {@code requirement:review}**
     * （评审属经理级动作，与「提交」分权）。无权限统一 403＋统一文案。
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

    @GetMapping("/requirements")
    public ResponseEntity<?> requirements(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 需求与设计）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "requirement:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.requirements().stream().map(r -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", r.code());
            row.put("title", r.title());
            row.put("level", r.level().label());
            row.put("status", r.status().label());
            row.put("proposer", r.proposer());
            row.put("referenced", r.isReferenced());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/requirements")
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody CreateRequirementRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 需求与设计）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "requirement:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Requirement r = service.createRequirement(request.code(), request.title(),
                    RequirementLevel.valueOf(request.level()), request.proposer());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", r.code(), "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/requirements/{code}/transitions")
    public ResponseEntity<?> transition(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody TransitionRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 需求与设计）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "requirement:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Requirement r = service.transition(code, RequirementStatus.valueOf(request.target()));
            return ResponseEntity.ok(Map.of("code", r.code(), "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/baselines")
    public ResponseEntity<?> createBaseline(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody CreateBaselineRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 需求与设计）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "requirement:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            BaselineSnapshot snap = service.createBaseline(request.baselineCode(),
                    request.domain(), request.projectCode(), request.itemCodes(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "baselineCode", snap.baselineCode(),
                    "version", snap.version(),
                    "contentHash", snap.contentHash()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/baselines/{code}/change-requests")
    public ResponseEntity<?> fileChange(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody ChangeRequestBody request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 需求与设计）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "requirement:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            ChangeRequest cr = service.fileChangeRequest(code, request.reason(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", cr.id(), "baselineCode", cr.baselineCode(), "status", cr.status()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/design-baselines")
    public ResponseEntity<?> submitDesign(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody DesignBaselineRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 需求与设计）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "requirement:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            DesignBaseline d = service.submitDesignBaseline(request.code(), request.designRef(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "code", d.code(), "status", d.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/design-baselines/{code}/reviews")
    public ResponseEntity<?> review(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody ReviewRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 需求与设计）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "requirement:review");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            DesignBaseline d = service.reviewDesignBaseline(code, request.approve(),
                    request.rejectReason(), user);
            return ResponseEntity.ok(Map.of("code", d.code(), "status", d.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    /** 领域拒绝→409 同款（反例口径：禁区分存在性细节）。 */
    private static ResponseEntity<?> conflict(RejectedException failure) {
        Reason reason = failure.reason();
        String message = switch (reason) {
            case ILLEGAL_TRANSITION -> "状态流转不被允许";
            case REFERENCED_REQUIREMENT -> "需求已被引用，禁止删除";
            case BASELINE_IMMUTABLE -> "基线快照不可修改";
            case DESIGN_BASELINE_NOT_PENDING -> "设计基线当前状态不允许该操作";
            case NOT_FOUND -> "对象不存在";
            case DUPLICATE -> "对象已存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }
}
