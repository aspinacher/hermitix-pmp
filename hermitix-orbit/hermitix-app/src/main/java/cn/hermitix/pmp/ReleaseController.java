package cn.hermitix.pmp;

import cn.hermitix.pmp.release.ReleaseService;
import cn.hermitix.pmp.release.ReleaseService.Acceptance;
import cn.hermitix.pmp.release.ReleaseService.CheckSheet;
import cn.hermitix.pmp.release.ReleaseService.CheckStatus;
import cn.hermitix.pmp.release.ReleaseService.RejectedException;
import cn.hermitix.pmp.release.ReleaseService.ReleaseOrder;
import cn.hermitix.pmp.release.ReleaseService.ReleaseStatus;
import cn.hermitix.pmp.release.ReleaseService.Repository;
import cn.hermitix.pmp.release.ReleaseService.SignVerdict;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
 * 发布与验收 API（REL-01 切片；契约与原型 m07-01/02/03 对齐）。
 *
 * <ul>
 *   <li>GET  /api/v1/release/orders —— 发布单列表；POST 同路径创建；</li>
 *   <li>POST /api/v1/release/orders/{code}/sheets —— 建检查单；
 *       POST /orders/{code}/checks/{item} 逐项确认；</li>
 *   <li>POST /api/v1/release/orders/{code}/release —— 放行；</li>
 *   <li>POST /api/v1/release/acceptances —— 开验收单；POST /acceptances/{code}/signs 签收；
 *       POST /acceptances/{code}/items/{req}/reopen 重开；
 *       POST /acceptances/{code}/completion 完成；</li>
 *   <li>POST /api/v1/release/orders/{code}/retrospectives —— 复盘关联。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/release")
public class ReleaseController {
    private final InMemoryReleaseRepository memoryRepository = new InMemoryReleaseRepository();
    private final ReleaseService.Repository repository;
    private final ReleaseService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧：无权限一律拒绝）。 */
    private final AccessController accessController;
    /** 项目可见性真源（条目裁剪：非成员不见条目；经 OrgController 暴露——OrganizationService 非 bean）。 */
    private final OrgController orgController;

    public ReleaseController(AuthController authController, AccessController accessController,
            OrgController orgController,
            org.springframework.beans.factory.ObjectProvider<ReleaseService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        this.orgController = orgController;
        ReleaseService.Repository jpa = jpaRepo.getIfAvailable();
        this.repository = jpa != null ? jpa : memoryRepository;
        this.service = new ReleaseService(this.repository);
        if (jpa == null) {
            this.memoryRepository.seedDemo();
        }
    }

    static final class InMemoryReleaseRepository implements Repository {
        private final Map<String, ReleaseOrder> releases = new LinkedHashMap<>();
        private final Map<String, CheckSheet> sheets = new LinkedHashMap<>();
        private final Map<String, Acceptance> acceptances = new LinkedHashMap<>();
        private final Map<String, Set<String>> retros = new LinkedHashMap<>();

        @Override
        public List<ReleaseOrder> releases() {
            return List.copyOf(releases.values());
        }

        @Override
        public Optional<ReleaseOrder> findRelease(String code) {
            return Optional.ofNullable(releases.get(code));
        }

        @Override
        public void putRelease(ReleaseOrder order) {
            releases.put(order.code(), order);
        }

        @Override
        public Optional<CheckSheet> findSheet(String releaseCode) {
            return Optional.ofNullable(sheets.get(releaseCode));
        }

        @Override
        public void putSheet(CheckSheet sheet) {
            sheets.put(sheet.releaseCode(), sheet);
        }

        @Override
        public List<Acceptance> acceptances(String releaseCode) {
            return acceptances.values().stream()
                    .filter(a -> a.releaseCode().equals(releaseCode)).toList();
        }

        @Override
        public Optional<Acceptance> findAcceptance(String code) {
            return Optional.ofNullable(acceptances.get(code));
        }

        @Override
        public void putAcceptance(Acceptance acceptance) {
            acceptances.put(acceptance.code(), acceptance);
        }

        @Override
        public List<String> retrospectives(String releaseCode) {
            return List.copyOf(retros.getOrDefault(releaseCode, Set.of()));
        }

        @Override
        public void putRetrospective(String releaseCode, String retroCode) {
            retros.computeIfAbsent(releaseCode, k -> new LinkedHashSet<>()).add(retroCode);
        }

        void seedDemo() {
            if (!releases.isEmpty()) {
                return;
            }
            Instant seedFrom = Instant.EPOCH;
            releases.put("REL-1", new ReleaseOrder("REL-1", "v1.0.0", "prod",
                    ReleaseStatus.DRAFT, "PRJ-SEED", Set.of(), null, null));
            List<cn.hermitix.pmp.release.ReleaseService.CheckItem> items = new ArrayList<>();
            items.add(new cn.hermitix.pmp.release.ReleaseService.CheckItem(
                    "CK-1", "构建产物", "", CheckStatus.PENDING, null, null));
            items.add(new cn.hermitix.pmp.release.ReleaseService.CheckItem(
                    "CK-2", "回归通过", "", CheckStatus.PENDING, null, null));
            sheets.put("REL-1", new CheckSheet("REL-1", List.copyOf(items)));
        }
    }

    public record CreateOrderRequest(String code, String version, String environment, String projectCode) {
    }

    public record ConfirmRequest(String status, String confirmer) {
    }

    public record OpenAcceptanceRequest(String code, String releaseCode,
            List<String> requirementCodes) {
    }

    public record SignRequest(String requirementCode, String verdict, String signer) {
    }

    public record LinkRetroRequest(String retroCode) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    /** 数据真源访问器（跨域同源口径——组合总览发布状态消费）。 */
    /**
     * 生效仓访问口（跨域只读消费同源用）——返回**服务实际使用的仓**（jpa 开启时为持久化仓，
     * 缺省为内存仓），不是私内存仓。
     *
     * <p>2026-12-08 治理批修正：原实现返回私内存仓，与服务所用 {@code repository} 是两份存储——
     * jpa 模式下跨域消费者读到的是空私仓（同源承诺落空）。禁再以私仓充当真源。
     */
    ReleaseService.Repository releaseRepository() {
        return repository;
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（2026-12-08 治理批）：发布域是**首个带项目维度**的业务域（ReleaseOrder 带
     * projectCode）→ 判定走**项目视图**：按发布单／验收单反查所属项目作为上下文；
     * 反查不到（无上下文）时只认全局角色（fail-closed）。
     */
    private ResponseEntity<?> forbiddenIfNoPermission(String user, String permissionCode,
            String projectCode) {
        if (accessController.decide(user, permissionCode, projectCode).allowed()) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", "无权限执行该操作"));
    }

    /** 按发布单号反查所属项目（发布单带 projectCode）；查不到则无上下文（null）。 */
    private String projectOfRelease(String code) {
        return service.findRelease(code).map(ReleaseService.ReleaseOrder::projectCode).orElse(null);
    }

    /** 按验收单号两级反查所属项目（验收单无 projectCode → 经 releaseCode → 发布单）。 */
    private String projectOfAcceptance(String acceptanceCode) {
        return service.findAcceptance(acceptanceCode)
                .map(acceptance -> projectOfRelease(acceptance.releaseCode()))
                .orElse(null);
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case CHECK_INCOMPLETE -> "检查项未全部确认，禁止放行";
            case CHECK_FAILED -> "存在不通过检查项，禁止放行";
            case ACCEPTANCE_INCOMPLETE -> "验收项未全部签收通过，禁止完成";
            case SIGNED_ITEM_READONLY -> "条目已签收，只读（需重开后重签）";
            case RELEASE_NOT_DRAFT -> "发布单非草稿态，禁止操作";
            case ACCEPTANCE_COMPLETED -> "验收单已完成，只读";
            case DUPLICATE -> "对象已存在";
            case NOT_FOUND -> "对象不存在";
            case REJECT_REASON_REQUIRED -> "驳回必填意见";
            case PROJECT_REQUIRED -> "发布单必须归属项目";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @GetMapping("/orders")
    public ResponseEntity<?> orders(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 读列表走**条目裁剪**（不设功能权限点，同组织域读口径）：本端点是跨项目列表，
        // 无项目上下文——若按功能权限点判定则只认全局角色，项目级成员连空列表都取不到
        // （反例：裁剪语义应是「200＋只见自己项目」，不是「403」）。
        // 条目裁剪（2026-12-08 治理批修真实数据越权）：原实现直接取全量发布单，
        // 任何登录用户可见**所有项目**的发布单——与 FR-M27「逐项目鉴权、无权限项目不出现」
        // 口径冲突（对比 OrgController／PortfolioController 均按成员裁剪）。现按可见项目裁剪。
        Set<String> visibleProjects = orgController.visibleProjectCodes(user);
        List<ReleaseService.ReleaseOrder> allOrders = service.releases();
        if (allOrders.isEmpty()) {  // 规则22⑨：全量为空＝数据未初始化（非空断言）
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "发布单列表为空（数据未初始化）"));
        }
        List<Map<String, Object>> items = allOrders.stream()
                .filter(o -> visibleProjects.contains(o.projectCode()))
                .map(o -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", o.code());
            row.put("version", o.version());
            row.put("environment", o.environment());
            row.put("status", o.status().label());
            return row;
        }).toList();
        // 裁剪后为空＝该账号无可见条目（200 空列表，禁误报「数据未初始化」）
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/orders")
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody CreateOrderRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：发布域按项目视图判定
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "release:write", request.projectCode());
        if (forbidden != null) {
            return forbidden;
        }
        try {
            ReleaseOrder o = service.create(request.code(), request.version(),
                    request.environment(), request.projectCode());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", o.code(), "status", o.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/orders/{code}/sheets")
    public ResponseEntity<?> createSheet(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody List<String> itemCodes) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：发布域按项目视图判定
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "release:write", projectOfRelease(code));
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.createSheet(code, itemCodes);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("releaseCode", code));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/orders/{code}/checks/{item}")
    public ResponseEntity<?> confirm(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @PathVariable("item") String item,
            @RequestBody ConfirmRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：发布域按项目视图判定
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "release:write", projectOfRelease(code));
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.confirm(code, item, CheckStatus.valueOf(request.status()),
                    request.confirmer());
            return ResponseEntity.ok(Map.of("releaseCode", code, "item", item));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/orders/{code}/release")
    public ResponseEntity<?> release(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：发布域按项目视图判定
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "release:write", projectOfRelease(code));
        if (forbidden != null) {
            return forbidden;
        }
        try {
            ReleaseOrder o = service.release(code, user);
            return ResponseEntity.ok(Map.of("code", o.code(), "status", o.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/acceptances")
    public ResponseEntity<?> openAcceptance(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody OpenAcceptanceRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：发布域按项目视图判定
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "release:write", projectOfRelease(request.releaseCode()));
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.openAcceptance(request.code(), request.releaseCode(),
                    request.requirementCodes());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", request.code()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/acceptances/{code}/signs")
    public ResponseEntity<?> sign(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody SignRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：发布域按项目视图判定
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "release:write", projectOfAcceptance(code));
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.sign(code, request.requirementCode(),
                    SignVerdict.valueOf(request.verdict()), request.signer());
            return ResponseEntity.ok(Map.of("acceptance", code,
                    "requirement", request.requirementCode()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/acceptances/{code}/items/{req}/reopen")
    public ResponseEntity<?> reopen(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @PathVariable("req") String req) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：发布域按项目视图判定
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "release:write", projectOfAcceptance(code));
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.reopenItem(code, req);
            return ResponseEntity.ok(Map.of("acceptance", code, "requirement", req));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/acceptances/{code}/completion")
    public ResponseEntity<?> complete(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：发布域按项目视图判定
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "release:write", projectOfAcceptance(code));
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Acceptance a = service.completeAcceptance(code);
            return ResponseEntity.ok(Map.of("code", a.code(), "completed", a.completed()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/orders/{code}/retrospectives")
    public ResponseEntity<?> linkRetro(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody LinkRetroRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：发布域按项目视图判定
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "release:write", projectOfRelease(code));
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.linkRetrospective(code, request.retroCode());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("release", code, "retro", request.retroCode()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
