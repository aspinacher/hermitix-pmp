package cn.hermitix.pmp;

import cn.hermitix.pmp.access.LayoutService;
import cn.hermitix.pmp.access.LayoutService.Layout;
import cn.hermitix.pmp.access.LayoutService.RejectedException;
import cn.hermitix.pmp.access.LayoutService.Repository;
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
 * 工作台布局 API（QA-20 切片；FR-M30：保存/加载/重置——按会话用户隔离，断点分键）。
 */
@RestController
@RequestMapping("/api/v1/access/layout")
public class LayoutController {
    private final InMemoryLayoutRepository repository = new InMemoryLayoutRepository();
    private final LayoutService service;
    private final AuthController authController;

    public LayoutController(AuthController authController,
            org.springframework.beans.factory.ObjectProvider<LayoutService.Repository> jpaRepo) {
        this.authController = authController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        LayoutService.Repository jpa = jpaRepo.getIfAvailable();
        LayoutService.Repository effective = jpa != null ? jpa : repository;
        this.service = new LayoutService(effective);
    }

    static final class InMemoryLayoutRepository implements Repository {
        private final Map<String, Layout> data = new java.util.HashMap<>();

        private String key(String user, String breakpoint) {
            return user + "/" + breakpoint;
        }

        @Override
        public Optional<Layout> find(String user, String breakpoint) {
            return Optional.ofNullable(data.get(key(user, breakpoint)));
        }

        @Override
        public void put(Layout layout) {
            data.put(key(layout.user(), layout.breakpoint()), layout);
        }

        @Override
        public void delete(String user, String breakpoint) {
            data.remove(key(user, breakpoint));
        }
    }

    public record SaveRequest(String breakpoint, String layoutJson) {
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    /** 保存（用户取会话——个人偏好按账号隔离，禁跨账号写）。 */
    @PostMapping
    public ResponseEntity<?> save(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) SaveRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        if (request == null || request.breakpoint() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            Layout layout = service.save(user, request.breakpoint(), request.layoutJson());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "user", layout.user(), "breakpoint", layout.breakpoint()));
        } catch (RejectedException failure) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "布局数据缺失"));
        }
    }

    /** 加载（损坏/版本不符回落默认——永不报错白屏）。 */
    @GetMapping("/{breakpoint}")
    public ResponseEntity<?> load(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("breakpoint") String breakpoint) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        String layoutJson = service.load(user, breakpoint);
        return ResponseEntity.ok(Map.of("breakpoint", breakpoint, "layout", layoutJson));
    }

    /** 重置默认。 */
    @PostMapping("/{breakpoint}/reset")
    public ResponseEntity<?> reset(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("breakpoint") String breakpoint) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        service.reset(user, breakpoint);
        return ResponseEntity.ok(Map.of("breakpoint", breakpoint, "reset", true));
    }
}
