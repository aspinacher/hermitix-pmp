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

    public MgmtController(AuthController authController,
            org.springframework.beans.factory.ObjectProvider<RequirementBaselineService.Repository> jpaRepo) {
        this.authController = authController;
        RequirementBaselineService.Repository jpa = jpaRepo.getIfAvailable();
        this.repository = jpa != null ? jpa : memoryRepository;
        this.service = new RequirementBaselineService(this.repository);
        if (jpa == null) {
            this.memoryRepository.seedDemo();
        }
    }

    /** 内存仓库＋演示种子（开发态；持久化按 Q1 排期）。 */
    InMemoryMgmtRepository mgmtRepository() {
        return memoryRepository;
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
