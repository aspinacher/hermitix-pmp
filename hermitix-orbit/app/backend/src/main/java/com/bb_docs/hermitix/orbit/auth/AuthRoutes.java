package com.bb_docs.hermitix.orbit.auth;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.security.Authenticator;
import com.bb_docs.hermitix.orbit.security.Captcha;
import com.bb_docs.hermitix.orbit.security.JwtService;
import com.bb_docs.hermitix.orbit.security.Totp;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 认证相关路由（属**平台内核**，不属任何插件）。
 *
 * <p>「角色与权限由 rbac 插件提供」——所以这里只做身份：注册、登录、取当前用户、登出、改密码。
 * rbac 插件未启用时账号仍可登录，只是没有任何权限点。</p>
 *
 * <p><b>没有内置管理员</b>：库中一个用户都没有时注册入口始终放行，第一个注册的用户即管理员
 * （见 {@link Authenticator#register}）。此后自助注册是否开放，由**基础配置**里的开关
 * （`sys_config` 的 {@value #REGISTRATION_KEY}）决定——管理员在页面上点一下即可开/关；
 * 该项尚未设置时回落到 {@link PlatformConfig#registrationEnabled}（环境变量默认值）。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class AuthRoutes {

    /** 基础配置里「自助注册开关」的键（与前端基础配置页一致） */
    public static final String REGISTRATION_KEY = "security.registration.enabled";

    private final JwtService jwt;
    private final Authenticator authenticator;
    private final PlatformConfig config;
    private final SystemConfigStore configStore;
    private final com.bb_docs.hermitix.orbit.data.TotpStore totps;

    public AuthRoutes(JwtService jwt, Authenticator authenticator, PlatformConfig config,
                      SystemConfigStore configStore, com.bb_docs.hermitix.orbit.data.TotpStore totps) {
        this.jwt = jwt;
        this.authenticator = authenticator;
        this.config = config;
        this.configStore = configStore;
        this.totps = totps;
    }

    public void register(Router router) {
        router.addPublic("GET", "/api/v1/auth/setup", (this::setup));
        router.addPublic("POST", "/api/v1/auth/register", (this::signUp));
        router.addPublic("POST", "/api/v1/auth/login", (this::login));
        // 图形验证码（H-5）：失败达阈值后登录要过人机校验，前端据此取题
        router.addPublic("GET", "/api/v1/auth/captcha", (this::captcha));
        router.add("GET", "/api/v1/auth/me", (ctx -> ctx.ok(ctx.user)));
        router.add("PUT", "/api/v1/auth/profile", (this::updateProfile));
        router.add("POST", "/api/v1/auth/logout", (ctx -> ctx.ok(Map.of("loggedOut", true))));
        router.add("PUT", "/api/v1/auth/password", (this::changePassword));
        // 二步验证（H-5，TOTP）：查看状态 / 生成密钥 / 启用 / 停用
        router.add("GET", "/api/v1/auth/totp", (this::totpStatus));
        router.add("POST", "/api/v1/auth/totp/setup", (this::totpSetup));
        router.add("POST", "/api/v1/auth/totp/enable", (this::totpEnable));
        router.add("POST", "/api/v1/auth/totp/disable", (this::totpDisable));
    }

    /** 自助注册是否开放：先看基础配置（可在页面上开/关），未设置时回落到环境变量默认值。 */
    private boolean registrationEnabled() {
        String stored = configStore.get(REGISTRATION_KEY);
        return stored == null ? config.registrationEnabled : Boolean.parseBoolean(stored);
    }

    /** 初始化状态：前端据此决定显示「创建管理员」还是「登录」；自助注册开放与否也一并给出。 */
    private Object setup(ScriptContext context) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("needsSetup", authenticator.userCount() == 0);
        result.put("registrationEnabled", registrationEnabled());
        return context.ok(result);
    }

    /** 注册：首个用户即管理员并直接签发令牌；此后自助注册须开启开关。 */
    private Object signUp(ScriptContext context) {
        if (authenticator.userCount() > 0 && !registrationEnabled()) {
            throw ApiException.business("自助注册未开启，请联系管理员创建账号");
        }
        Map<String, Object> body = context.request.body();
        Map<String, Object> user = authenticator.register(
                asString(body.get("username")), asString(body.get("password")),
                asString(body.get("nickname")), asString(body.get("email")));
        long userId = ((Number) user.get("userId")).longValue();
        return context.ok(tokenPayload(userId, asString(user.get("username"))));
    }

    /** 登录：校验口令后签发访问令牌。 */
    private Object login(ScriptContext context) {
        Map<String, Object> body = context.request.body();
        String username = asString(body.get("username"));
        String password = asString(body.get("password"));
        LoginGuard.ensureNotLocked(context, username);   // 失败到阈值后锁定（H-5）
        // 图形验证码（H-5）：失败达阈值后先过人机校验；缺 token / 答案错都记一次失败（防机器人）
        if (LoginGuard.failureCount(context, username) >= Captcha.AFTER_FAILURES) {
            String captchaToken = asString(body.get("captchaToken"));
            String captchaAnswer = asString(body.get("captchaAnswer"));
            if (!Captcha.verify(config.jwtSecret, captchaToken, captchaAnswer)) {
                LoginGuard.recordFailure(context, username);
                throw ApiException.business(captchaToken == null || captchaToken.isEmpty()
                        ? "登录失败次数较多，请输入图形验证码" : "图形验证码错误");
            }
        }
        Map<String, Object> user = authenticator.authenticate(username, password);
        if (user == null) {
            LoginGuard.recordFailure(context, username);
            // 不区分「账号不存在」与「口令错误」，避免账号枚举
            throw ApiException.business("用户名或密码错误");
        }
        long userId = ((Number) user.get("id")).longValue();
        // 二步验证（H-5）：口令对之后，若该用户启用了 TOTP，还要一次性验证码
        Object totpGuard = verifyTotp(context, userId, body.get("totpCode"));
        if (totpGuard != null) {
            return totpGuard;   // 缺码 → 提示前端补码（不是失败）；错码已记失败并抛异常
        }
        LoginGuard.clear(context, username);   // 两关都过才清零
        return context.ok(tokenPayload(userId, asString(user.get("username"))));
    }

    /**
     * 二步验证闸口：用户启用 TOTP 时校验 `totpCode`。
     *
     * @return 需要前端补码时返回「totpRequired」信封；通过时返回 null；错码抛业务异常（并记一次失败）
     */
    private Object verifyTotp(ScriptContext context, long userId, Object rawCode) {
        Map<String, Object> row = totps.byUser(userId);
        if (row == null || !truthy(row.get("enabled"))) {
            return null;
        }
        String code = asString(rawCode);
        if (code == null || code.isEmpty()) {
            return context.ok(Map.of("totpRequired", true));
        }
        if (!Totp.verify(String.valueOf(row.get("secret")), code, System.currentTimeMillis() / 1000)) {
            LoginGuard.recordFailure(context, asString(context.request.body().get("username")));
            throw ApiException.business("二步验证码错误");
        }
        return null;
    }

    /** 出图形验证码（匿名）：登录失败达阈值后，前端据此展示题面并在登录时回传 token + 答案。 */
    private Object captcha(ScriptContext context) {
        Captcha.Challenge challenge = Captcha.issue(config.jwtSecret);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", challenge.token());
        result.put("question", challenge.question());
        return context.ok(result);
    }

    /** 二步验证状态。 */
    private Object totpStatus(ScriptContext context) {
        long userId = currentUserId(context);
        Map<String, Object> row = totps.enabled(userId);
        return context.ok(Map.of("enabled", row != null && truthy(row.get("enabled"))));
    }

    /** 生成 / 重新生成密钥（尚未启用，需再用 {@link #totpEnable} 验码启用）。 */
    private Object totpSetup(ScriptContext context) {
        long userId = currentUserId(context);
        String username = asString(context.user.get("username"));
        String secret = Totp.generateSecret();
        String now = context.now();
        int updated = totps.reset(secret, now, userId);
        if (updated == 0) {
            totps.insertDisabled(userId, secret, now);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("secret", secret);
        result.put("otpauthUrl", Totp.otpauthUrl("Hermitix", username, secret));
        return context.ok(result);
    }

    /** 启用：用认证器当前验证码证明 App 已配对成功。 */
    private Object totpEnable(ScriptContext context) {
        long userId = currentUserId(context);
        Map<String, Object> row = totps.secret(userId);
        if (row == null) {
            throw ApiException.business("请先生成二步验证密钥");
        }
        if (!Totp.verify(String.valueOf(row.get("secret")), asString(context.request.body().get("code")),
                System.currentTimeMillis() / 1000)) {
            throw ApiException.business("验证码错误");
        }
        totps.enable(context.now(), userId);
        return context.ok(Map.of("enabled", true));
    }

    /** 停用：同样要一次性验证码，避免仅凭会话就摘掉二步验证。 */
    private Object totpDisable(ScriptContext context) {
        long userId = currentUserId(context);
        Map<String, Object> row = totps.byUser(userId);
        if (row == null || !truthy(row.get("enabled"))) {
            return context.ok(Map.of("enabled", false));
        }
        if (!Totp.verify(String.valueOf(row.get("secret")), asString(context.request.body().get("code")),
                System.currentTimeMillis() / 1000)) {
            throw ApiException.business("验证码错误");
        }
        totps.disable(context.now(), userId);
        return context.ok(Map.of("enabled", false));
    }

    private static long currentUserId(ScriptContext context) {
        return ((Number) context.user.get("userId")).longValue();
    }

    private static boolean truthy(Object value) {
        if (value instanceof Boolean flag) {
            return flag;
        }
        if (value instanceof Number number) {
            return number.intValue() != 0;
        }
        return value != null && ("true".equalsIgnoreCase(value.toString()) || "1".equals(value.toString()));
    }

    /** 更新本人资料（昵称 / 邮箱 / 手机 / 部门 / 头像）；返回更新后的当前用户视图。 */
    private Object updateProfile(ScriptContext context) {
        Map<String, Object> body = context.request.body();
        long userId = ((Number) context.user.get("userId")).longValue();
        return context.ok(authenticator.updateProfile(
                userId, asString(body.get("nickname")), asString(body.get("email")),
                asString(body.get("phone")), asString(body.get("department")), asString(body.get("avatar"))));
    }

    /** 修改本人密码；成功后此前签发的令牌一律失效。 */
    private Object changePassword(ScriptContext context) {
        Map<String, Object> body = context.request.body();
        long userId = ((Number) context.user.get("userId")).longValue();
        authenticator.changePassword(userId, asString(body.get("oldPassword")), asString(body.get("newPassword")));
        return context.ok(Map.of("changed", true));
    }

    private Map<String, Object> tokenPayload(long userId, String username) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("accessToken", jwt.issue(userId, username));
        payload.put("tokenType", "Bearer");
        payload.put("expiresIn", jwt.getTtlSeconds());
        return payload;
    }

    private static String asString(Object value) {
        return value == null ? null : value.toString();
    }

}
