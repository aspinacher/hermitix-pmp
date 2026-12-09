package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.CharterService;
import cn.hermitix.pmp.mgmt.CharterService.Charter;
import cn.hermitix.pmp.mgmt.CharterService.Influence;
import cn.hermitix.pmp.mgmt.CharterService.Milestone;
import cn.hermitix.pmp.mgmt.CharterService.RejectedException;
import cn.hermitix.pmp.mgmt.CharterService.RejectedException.Reason;
import cn.hermitix.pmp.mgmt.CharterService.Repository;
import cn.hermitix.pmp.mgmt.CharterService.Stakeholder;
import java.math.BigDecimal;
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
 * 立项管理 API（MGMT-03 切片；契约与原型 m06-01/02/03 对齐）。
 *
 * <ul>
 *   <li>GET  /api/v1/mgmt/charters —— 立项单列表；</li>
 *   <li>POST /api/v1/mgmt/charters —— 创建立项单；</li>
 *   <li>POST /api/v1/mgmt/charters/{code}/transitions —— 状态流转；</li>
 *   <li>POST /api/v1/mgmt/charters/{code}/requirements/{req} —— 挂需求（激活后）；</li>
 *   <li>GET  /api/v1/mgmt/charters/{code}/milestones —— 里程碑列表；
 *       POST 同路径新建；</li>
 *   <li>GET/POST /api/v1/mgmt/charters/{code}/stakeholders —— 干系人列表/添加；
 *       POST /stakeholders/{id}/references 登记引用；
 *       POST /stakeholders/{id}/removal 移除。</li>
 * </ul>
 *
 * <p>反例口径：非法跃迁/草稿挂需求/被引用干系人禁删一律按 Reason 映射 409 同款；
 * 无会话 401（禁匿名探测）。
 */
@RestController
@RequestMapping("/api/v1/mgmt")
public class CharterController {
    private final InMemoryCharterRepository memoryRepository = new InMemoryCharterRepository();
    private final CharterService.Repository repository;
    private final CharterService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋FR-M06 立项/里程碑/干系人）。 */
    private final AccessController accessController;

    public CharterController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<CharterService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1-P1：jpa 模式（hermitix.persistence.charter=jpa）用 H2 适配器；缺省内存＋幂等种子
        CharterService.Repository jpa = jpaRepo.getIfAvailable();
        this.repository = jpa != null ? jpa : memoryRepository;
        this.service = new CharterService(this.repository);
        if (jpa == null) {
            this.memoryRepository.seedDemo();
        }
    }

    /** 内存仓库＋演示种子（Q1 前持久化）。 */
    static final class InMemoryCharterRepository implements Repository {
        private final Map<String, Charter> charters = new LinkedHashMap<>();
        private final Map<String, List<Milestone>> milestones = new LinkedHashMap<>();
        private final Map<String, Stakeholder> stakeholders = new LinkedHashMap<>();

        @Override
        public List<Charter> charters() {
            return List.copyOf(charters.values());
        }

        @Override
        public Optional<Charter> findCharter(String code) {
            return Optional.ofNullable(charters.get(code));
        }

        @Override
        public void putCharter(Charter charter) {
            charters.put(charter.code(), charter);
        }

        @Override
        public List<Milestone> milestones(String charterCode) {
            return List.copyOf(milestones.getOrDefault(charterCode, List.of()));
        }

        @Override
        public void putMilestone(Milestone milestone) {
            List<Milestone> list = milestones.computeIfAbsent(milestone.charterCode(),
                    k -> new ArrayList<>());
            list.removeIf(m -> m.code().equals(milestone.code()));
            list.add(milestone);
        }

        @Override
        public List<Stakeholder> stakeholders(String charterCode) {
            return stakeholders.values().stream()
                    .filter(s -> s.charterCode().equals(charterCode)).toList();
        }

        @Override
        public Optional<Stakeholder> findStakeholder(String id) {
            return Optional.ofNullable(stakeholders.get(id));
        }

        @Override
        public void putStakeholder(Stakeholder stakeholder) {
            stakeholders.put(stakeholder.id(), stakeholder);
        }

        /** 幂等种子（空库时；EPOCH 自始有效口径）。 */
        void seedDemo() {
            if (!charters.isEmpty()) {
                return;
            }
            Instant seedFrom = Instant.EPOCH;
            charters.put("CH-01", new Charter("CH-01", "智慧园区一期", "zhangqm",
                    cn.hermitix.pmp.mgmt.CharterService.CharterStatus.ACTIVATED, seedFrom));
            charters.put("CH-02", new Charter("CH-02", "零售中台改造", "lisi",
                    cn.hermitix.pmp.mgmt.CharterService.CharterStatus.DRAFT, seedFrom));
            milestones.put("CH-01", new ArrayList<>(List.of(
                    new Milestone("MS-1", "CH-01", "需求基线", new BigDecimal("100000"),
                            seedFrom.plusSeconds(86400 * 30)),
                    new Milestone("MS-2", "CH-01", "设计基线", new BigDecimal("50000"),
                            seedFrom.plusSeconds(86400 * 60)))));
            stakeholders.put("SH-1", new Stakeholder("SH-1", "CH-01", "甲方代表",
                    "决策人", Influence.HIGH, "email", true, java.util.Set.of()));
        }
    }

    public record CreateCharterRequest(String code, String name) {
    }

    public record TransitionRequest(String target) {
    }

    public record CreateMilestoneRequest(String code, String name,
            String amount, String dueDate) {
    }

    public record AddStakeholderRequest(String id, String name, String role,
            String influence, String channel, boolean notifyEnabled) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（FR-M06 需求与设计·立项部分）：查看立项/里程碑/干系人需 {@code charter:read}；
     * 维护立项/里程碑/干系人需 {@code charter:write}；**登记干系人影响引用需 {@code charter:stakeholder}**
     * （个人影响力数据写入，独立授权以便单独授予组织管理类角色）。无权限统一 403＋统一文案。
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

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case ILLEGAL_TRANSITION -> "状态流转不被允许";
            case CHARTER_NOT_ACTIVATED -> "立项单未激活，禁止挂需求";
            case REFERENCED_STAKEHOLDER -> "干系人已被通知/验收引用，禁止移除";
            case DUPLICATE -> "对象已存在";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @GetMapping("/charters")
    public ResponseEntity<?> charters(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 立项/里程碑/干系人）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "charter:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.charters().stream().map(c -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", c.code());
            row.put("name", c.name());
            row.put("owner", c.owner());
            row.put("status", c.status().label());
            return row;
        }).toList();
        if (items.isEmpty()) {  // 规则22⑨：结果集空即判失效
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "立项单列表为空（数据未初始化）"));
        }
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/charters")
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody CreateCharterRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 立项/里程碑/干系人）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "charter:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Charter c = service.create(request.code(), request.name(), user);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", c.code(), "status", c.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/charters/{code}/transitions")
    public ResponseEntity<?> transition(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody TransitionRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 立项/里程碑/干系人）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "charter:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Charter c = service.transition(code,
                    cn.hermitix.pmp.mgmt.CharterService.CharterStatus.valueOf(request.target()));
            return ResponseEntity.ok(Map.of("code", c.code(), "status", c.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/charters/{code}/requirements/{req}")
    public ResponseEntity<?> attach(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @PathVariable("req") String req) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 立项/里程碑/干系人）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "charter:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.attachRequirement(code, req);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("charter", code, "requirement", req));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/charters/{code}/milestones")
    public ResponseEntity<?> milestones(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 立项/里程碑/干系人）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "charter:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.milestones(code).stream()
                .filter(m -> !m.code().startsWith("REQ:"))
                .map(m -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("code", m.code());
                    row.put("name", m.name());
                    row.put("amount", m.amount());
                    return row;
                }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/charters/{code}/milestones")
    public ResponseEntity<?> createMilestone(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody CreateMilestoneRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 立项/里程碑/干系人）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "charter:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Milestone m = service.createMilestone(request.code(), code, request.name(),
                    new BigDecimal(request.amount()), Instant.parse(request.dueDate()));
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", m.code(), "amount", m.amount()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/charters/{code}/stakeholders")
    public ResponseEntity<?> stakeholders(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 立项/里程碑/干系人）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "charter:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.stakeholders(code).stream().map(s -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", s.id());
            row.put("name", s.name());
            row.put("role", s.role());
            row.put("influence", s.influence().label());
            row.put("notifyEnabled", s.notifyEnabled());
            row.put("referenced", s.isReferenced());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/charters/{code}/stakeholders")
    public ResponseEntity<?> addStakeholder(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody AddStakeholderRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 立项/里程碑/干系人）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "charter:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Stakeholder s = service.addStakeholder(request.id(), code, request.name(),
                    request.role(), Influence.valueOf(request.influence()),
                    request.channel(), request.notifyEnabled());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("id", s.id(), "influence", s.influence().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/stakeholders/{id}/references")
    public ResponseEntity<?> reference(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("id") String id, @RequestBody Map<String, String> request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 立项/里程碑/干系人）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "charter:stakeholder");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.addStakeholderReference(id, request.getOrDefault("referencer", "UNKNOWN"));
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("id", id, "referenced", true));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/stakeholders/{id}/removal")
    public ResponseEntity<?> remove(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("id") String id) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M06 立项/里程碑/干系人）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "charter:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.removeStakeholder(id);
            return ResponseEntity.noContent().build();
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
