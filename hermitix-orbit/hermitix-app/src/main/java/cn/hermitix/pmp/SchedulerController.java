package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.SchedulerService;
import cn.hermitix.pmp.testing.SchedulerService.Node;
import cn.hermitix.pmp.testing.SchedulerService.RejectedException;
import cn.hermitix.pmp.testing.SchedulerService.Repository;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 执行机与调度 API（QA-09 切片；FR-M15：注册/心跳/领取/回执/位点）。
 */
@RestController
@RequestMapping("/api/v1/testing/scheduler")
public class SchedulerController {
    private final InMemorySchedulerRepository repository = new InMemorySchedulerRepository();
    private final SchedulerService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧）。 */
    private final AccessController accessController;

    public SchedulerController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<SchedulerService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        SchedulerService.Repository jpa = jpaRepo.getIfAvailable();
        SchedulerService.Repository effective = jpa != null ? jpa : repository;
        this.service = new SchedulerService(effective);
    }

    static final class InMemorySchedulerRepository implements Repository {
        private final Map<String, Node> nodes = new java.util.LinkedHashMap<>();
        private final Map<String, List<SchedulerService.TaskReport>> reports = new java.util.LinkedHashMap<>();
        private final List<String> pending = new java.util.ArrayList<>(List.of("TASK-1", "TASK-2", "TASK-3"));
        private final List<String> samples = new java.util.ArrayList<>();
        private final Map<String, Integer> offsets = new java.util.LinkedHashMap<>();

        @Override
        public Optional<Node> findNode(String nodeId) {
            return Optional.ofNullable(nodes.get(nodeId));
        }

        @Override
        public void putNode(Node node) {
            nodes.put(node.id(), node);
        }

        @Override
        public List<SchedulerService.TaskReport> reports(String taskId) {
            return List.copyOf(reports.getOrDefault(taskId, List.of()));
        }

        @Override
        public void putReport(SchedulerService.TaskReport report) {
            reports.computeIfAbsent(report.taskId(), k -> new java.util.ArrayList<>()).add(report);
        }

        @Override
        public List<String> pendingTasks() {
            return List.copyOf(pending);
        }

        @Override
        public void removePendingTask(String taskId) {
            pending.remove(taskId);
        }

        @Override
        public boolean samplePersisted(String taskId) {
            return samples.contains(taskId);
        }

        @Override
        public void putSample(String taskId) {
            samples.add(taskId);
        }

        @Override
        public int committedOffset(String taskId) {
            return offsets.getOrDefault(taskId, 0);
        }

        @Override
        public void putOffset(String taskId, int offset) {
            offsets.put(taskId, offset);
        }
    }

    public record RegisterRequest(String nodeId, String address) {
    }

    public record ClaimRequest(String nodeId, String taskId) {
    }

    public record ReportRequest(String taskId, String nodeId, int seq, String state,
            String detail) {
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
     * <p>FR-M02 接口侧＋执行平面调度：节点注册/心跳/认领/回执/偏移/采样全属执行平面写入，统一需 scheduler:write。无权限统一 403＋统一文案。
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
            case NOT_READY -> "节点未就绪（未心跳或租约到期），拒绝接任务";
            case LEASE_HELD -> "任务已被其他节点领取";
            case DUPLICATE -> "节点已注册";
            case OFFSET_NEEDS_SAMPLE -> "样本未落库，禁止提交位点";
            case NOT_FOUND -> "对象不存在";
            case STALE_REPORT -> "回执落后于最新状态";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping("/nodes")
    public ResponseEntity<?> register(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) RegisterRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋执行平面调度：节点注册/心跳/认领/回执/偏移/采样全属执行平面写入，统一需 scheduler:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "scheduler:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.nodeId() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            Node node = service.register(request.nodeId(), request.address());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("nodeId", node.id(), "ready", false));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/nodes/{nodeId}/heartbeat")
    public ResponseEntity<?> heartbeat(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("nodeId") String nodeId) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋执行平面调度：节点注册/心跳/认领/回执/偏移/采样全属执行平面写入，统一需 scheduler:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "scheduler:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Node node = service.heartbeat(nodeId);
            return ResponseEntity.ok(Map.of("nodeId", node.id(), "ready", true));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/claims")
    public ResponseEntity<?> claim(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody ClaimRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋执行平面调度：节点注册/心跳/认领/回执/偏移/采样全属执行平面写入，统一需 scheduler:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "scheduler:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Node node = service.claim(request.nodeId(), request.taskId());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "nodeId", node.id(), "taskId", node.currentTask()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/reports")
    public ResponseEntity<?> report(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody ReportRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋执行平面调度：节点注册/心跳/认领/回执/偏移/采样全属执行平面写入，统一需 scheduler:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "scheduler:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            SchedulerService.TaskReport report = service.progress(request.taskId(),
                    request.nodeId(), request.seq(), request.state(), request.detail());
            return ResponseEntity.ok(Map.of("taskId", report.taskId(),
                    "seq", report.seq(), "state", report.state()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/offsets")
    public ResponseEntity<?> offset(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestParam("taskId") String taskId, @RequestParam("offset") int offset,
            @RequestBody(required = false) Map<String, String> body) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋执行平面调度：节点注册/心跳/认领/回执/偏移/采样全属执行平面写入，统一需 scheduler:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "scheduler:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            int committed = service.commitOffset(taskId, offset);
            return ResponseEntity.ok(Map.of("taskId", taskId, "offset", committed));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/samples")
    public ResponseEntity<?> sample(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestParam("taskId") String taskId) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋执行平面调度：节点注册/心跳/认领/回执/偏移/采样全属执行平面写入，统一需 scheduler:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "scheduler:write");
        if (forbidden != null) {
            return forbidden;
        }
        service.persistSample(taskId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("taskId", taskId, "persisted", true));
    }
}
