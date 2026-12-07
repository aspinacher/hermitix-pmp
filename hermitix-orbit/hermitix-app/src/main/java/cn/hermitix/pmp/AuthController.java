package cn.hermitix.pmp;

import cn.hermitix.pmp.auth.AuthenticationService;
import cn.hermitix.pmp.auth.InMemoryAuthStores;
import cn.hermitix.pmp.auth.PasswordHasher;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证 API（AUTH-01 切片；契约与原型 m01-01/m01-02 调用形态对齐）。
 *
 * <ul>
 *   <li>POST /api/v1/auth/login —— 口令＋TOTP 登录；失败一律 401＋统一消息（禁账号枚举）；</li>
 *   <li>POST /api/v1/auth/logout —— 服务端撤销会话（204）；</li>
 *   <li>GET  /api/v1/auth/session —— 会话自检（200/401，消息禁区分无效/过期/已撤销）。</li>
 * </ul>
 *
 * <p>装配说明（治理边界）：本控制器的用户/会话/风控存储目前用内存实现（BASE-03
 * 骨架延续）；持久化（切片 DDL＋可重复初始化，IR-13）按规划逐片替换，接口不变。
 * 演示种子账号仅在应用就绪且无同名账号时写入（幂等，禁覆盖存量）。
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    public static final String DEMO_USER = "zhangqm";
    private static final String DEMO_PASSWORD = "Passw0rd-2026";

    private final InMemoryAuthStores stores;
    private final AuthenticationService service;

    public AuthController() {
        this.stores = new InMemoryAuthStores();
        this.service = new AuthenticationService(stores.users(), stores.sessions(), stores.risks());
    }

    /** 幂等种子：演示账号（真实实施由组织切片 S3 的用户供给替代）。 */
    @EventListener(ApplicationReadyEvent.class)
    public void seedDemoUser() {
        if (stores.users().find(DEMO_USER).isPresent()) {
            return;
        }
        PasswordHasher hasher = new PasswordHasher();
        stores.user(DEMO_USER, hasher.hash(DEMO_PASSWORD),
                Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes()));
    }

    public record LoginRequest(String username, String password, String totp) {
    }

    public record LoginResponse(String token, String username, String expiresAt) {
    }

    public record SessionResponse(String username, String expiresAt) {
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request) {
        try {
            AuthenticationService.Session session = service.login(
                    request.username(), request.password(), request.totp(), "web");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("token", session.token());
            body.put("username", session.username());
            body.put("expiresAt", session.expiresAt().toString());
            return ResponseEntity.ok(body);
        } catch (AuthenticationService.AuthenticationException failure) {
            // 401＋统一消息（failure.getMessage() 已是统一文案；禁外泄 reason）
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", failure.getMessage()));
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@RequestHeader(value = "Authorization", required = false) String header) {
        service.logout(bearerToken(header));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/session")
    public ResponseEntity<?> session(@RequestHeader(value = "Authorization", required = false) String header) {
        Optional<AuthenticationService.Session> found = service.resolve(bearerToken(header));
        if (found.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "会话无效或已过期"));
        }
        return ResponseEntity.ok(Map.of(
                "username", found.get().username(),
                "expiresAt", found.get().expiresAt().toString()));
    }

    /** 会话令牌→用户名（跨控制器复用：AccessController 的判定链需要当前身份；无效返回 null）。 */
    public String currentUser(String authorizationHeader) {
        return service.resolve(bearerToken(authorizationHeader))
                .map(session -> session.username()).orElse(null);
    }

    private static String bearerToken(String header) {
        if (header == null || !header.startsWith("Bearer ")) {
            return "";
        }
        return header.substring("Bearer ".length()).trim();
    }
}
