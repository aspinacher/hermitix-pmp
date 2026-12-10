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
 * <p>装配说明（2026-12-08 治理批修正）：本控制器此前**永远**使用内存实现（BASE-03 骨架延续），
 * 导致 {@code AuthJpaAdapter}（auth 域 jpa 适配器）成为死代码——即便开启
 * {@code hermitix.persistence.auth=jpa}，用户/会话/风控仍只存内存，重启即全部丢失。
 * 现与其余各域同口径：注入 {@code ObjectProvider<AuthJpaAdapter>}，开启时消费**生效持久化仓**，
 * 缺省仍用内存仓（双模式可选，接口不变）。
 * 演示种子账号仅在应用就绪且无同名账号时写入（幂等，禁覆盖存量）。
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    public static final String DEMO_USER = "zhangqm";
    /**
     * 第二演示账号（2026-12-08 治理批新增）：M02 授权种子已为 lisi 授 org-admin 全局角色，
     * 但认证侧只种 zhangqm → 两种子不一致，lisi 无法登录验证「组织管理权限」与
     * 「用例域无权限」的拒绝路径。此处补齐认证侧种子，使 M02 角色矩阵可被真实登录验证。
     */
    public static final String SECOND_DEMO_USER = "lisi";
    /**
     * 第三演示账号（2026-12-08 治理批新增）：**不持任何角色** —— 作为「有会话但无功能权限」
     * 的拒绝路径被测主体（各域接口侧 403 的验证需要这样一个主体）。
     */
    public static final String THIRD_DEMO_USER = "wangwu";
    /** 第四演示账号（G41 读裁剪专用：无角色测试主体，读裁剪测试对其授项目角色——与 wangwu 隔离，防跨类 seed 污染）。 */
    public static final String FOURTH_DEMO_USER = "zhangsan";
    private static final String DEMO_PASSWORD = "Passw0rd-2026";

    private final InMemoryAuthStores stores;
    private final AuthenticationService service;
    /** jpa 模式的生效适配器（缺省为空＝内存模式）。 */
    private final cn.hermitix.pmp.infra.AuthJpaAdapter jpaAdapter;

    public AuthController(
            org.springframework.beans.factory.ObjectProvider<cn.hermitix.pmp.infra.AuthJpaAdapter> jpaAuth) {
        this.stores = new InMemoryAuthStores();
        this.jpaAdapter = jpaAuth.getIfAvailable();
        // 生效仓：jpa 开启走持久化（会话跨重启有效），缺省走内存（开发态零依赖）。
        // 用户/风控两端口由适配器直接实现；会话端口是适配器的内聚类（find 签名与用户端口冲突）。
        this.service = this.jpaAdapter != null
                ? new AuthenticationService(this.jpaAdapter, this.jpaAdapter.sessions(), this.jpaAdapter)
                : new AuthenticationService(stores.users(), stores.sessions(), stores.risks());
    }

    /** 幂等种子：演示账号（真实实施由组织切片 S3 的用户供给替代）。 */
    @EventListener(ApplicationReadyEvent.class)
    public void seedDemoUser() {
        PasswordHasher hasher = new PasswordHasher();
        String hash = hasher.hash(DEMO_PASSWORD);
        String secret = Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        if (jpaAdapter != null) {
            // jpa 模式：经适配器 seedUser 写入（其内含幂等判断，禁绕过——直写仓会覆盖存量口令哈希）
            jpaAdapter.seedUser(DEMO_USER, hash, secret);
            // 第二演示账号（幂等；与内存模式同口径）
            jpaAdapter.seedUser(SECOND_DEMO_USER, hash, secret);
            // 第三演示账号（无任何角色——403 拒绝路径被测主体）
            jpaAdapter.seedUser(THIRD_DEMO_USER, hash, secret);
            jpaAdapter.seedUser(FOURTH_DEMO_USER, hash, secret);
            return;
        }
        if (stores.users().find(DEMO_USER).isPresent()) {
            // 第二演示账号同样幂等（已存在则不覆盖存量口令哈希）
            if (stores.users().find(SECOND_DEMO_USER).isEmpty()) {
                stores.user(SECOND_DEMO_USER, hash, secret);
            }
            if (stores.users().find(THIRD_DEMO_USER).isEmpty()) {
                stores.user(THIRD_DEMO_USER, hash, secret);
            }
            if (stores.users().find(FOURTH_DEMO_USER).isEmpty()) {
                stores.user(FOURTH_DEMO_USER, hash, secret);
            }
            return;
        }
        stores.user(DEMO_USER, hash, secret);
        stores.user(SECOND_DEMO_USER, hash, secret);
        stores.user(THIRD_DEMO_USER, hash, secret);
        stores.user(FOURTH_DEMO_USER, hash, secret);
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
