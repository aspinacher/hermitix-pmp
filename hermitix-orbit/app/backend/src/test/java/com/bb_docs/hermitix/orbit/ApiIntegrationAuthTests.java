package com.bb_docs.hermitix.orbit;

import com.bb_docs.hermitix.orbit.security.Totp;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 认证接口：初始化 / 注册开关 / 当前用户 / 改资料 / 登出，以及**登录锁定与图形验证码**、
 * **二步验证（TOTP）全周期**、**改密码成功**。涉及失败计数的用例一律用**独立用户名**，避免污染 admin。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class ApiIntegrationAuthTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    private static long epochSeconds() {
        return System.currentTimeMillis() / 1000;
    }

    @Test
    void authEdges() throws Exception {
        assertEquals(200, sendAnon("GET", "/api/v1/auth/setup").statusCode());
        assertTrue(!Integer.valueOf(0).equals(json(send("POST", "/api/v1/auth/register",
                map("username", "regprobe", "password", "Reg@123456", "nickname", "探测"))).get("code")),
                "注册默认应关闭");

        assertOk("GET", "/api/v1/auth/me", null);
        assertOk("PUT", "/api/v1/auth/profile", map("nickname", "平台管理员改"));
        assertOk("POST", "/api/v1/auth/logout", map());
        assertOk("GET", "/api/v1/auth/totp", null);
        assertTrue(!Integer.valueOf(0).equals(json(send("PUT", "/api/v1/auth/password",
                map("oldPassword", "wrong-old", "newPassword", "New@123456"))).get("code")),
                "旧密码不对应拒绝");
    }

    @Test
    void captchaAndLockout() throws Exception {
        // 生成图形验证码（匿名）
        Map<String, Object> challenge = data(sendAnon("GET", "/api/v1/auth/captcha"));
        String captchaToken = (String) challenge.get("token");
        assertNotNull(captchaToken, "应签发验证码 token");

        // 用**不存在的用户名**连续失败到阈值（不影响真账号）
        for (int i = 0; i < 3; i++) {
            send("POST", "/api/v1/auth/login", map("username", "lockprobe", "password", "wrong"));
        }
        // 达阈值后：缺验证码 → 提示输入图形验证码
        assertEquals(1006, json(send("POST", "/api/v1/auth/login",
                map("username", "lockprobe", "password", "wrong"))).get("code"));
        // 带 token 但答案错 → 图形验证码错误
        assertEquals(1006, json(send("POST", "/api/v1/auth/login", map("username", "lockprobe",
                "password", "wrong", "captchaToken", captchaToken, "captchaAnswer", "zzz"))).get("code"));
    }

    @Test
    void totpLifecycle() throws Exception {
        create("POST", "/api/v1/users", map("username", "totpuser", "password", "Tp@123456",
                "nickname", "二步用户", "roles", List.of()));
        String token = (String) data(send("POST", "/api/v1/auth/login",
                map("username", "totpuser", "password", "Tp@123456"))).get("accessToken");

        String secret = (String) data(sendAs("POST", "/api/v1/auth/totp/setup", token, null)).get("secret");
        assertNotNull(secret, "setup 应返回密钥");
        // 错码启用 → 拒绝；对码启用 → 成功
        assertEquals(1006, json(sendAs("POST", "/api/v1/auth/totp/enable", token, map("code", "000000"))).get("code"));
        assertEquals(0, json(sendAs("POST", "/api/v1/auth/totp/enable", token,
                map("code", Totp.code(secret, epochSeconds())))).get("code"));

        // 登录：缺码 → totpRequired；错码 → 拒绝；对码 → 发令牌
        assertEquals(Boolean.TRUE, data(send("POST", "/api/v1/auth/login",
                map("username", "totpuser", "password", "Tp@123456"))).get("totpRequired"));
        assertEquals(1006, json(send("POST", "/api/v1/auth/login",
                map("username", "totpuser", "password", "Tp@123456", "totpCode", "000000"))).get("code"));
        assertNotNull((String) data(send("POST", "/api/v1/auth/login", map("username", "totpuser",
                "password", "Tp@123456", "totpCode", Totp.code(secret, epochSeconds())))).get("accessToken"));

        // 停用（需一次性码）
        assertEquals(0, json(sendAs("POST", "/api/v1/auth/totp/disable", token,
                map("code", Totp.code(secret, epochSeconds())))).get("code"));
    }

    @Test
    void changePasswordSuccess() throws Exception {
        create("POST", "/api/v1/users", map("username", "pwuser", "password", "Pw@123456",
                "nickname", "改密用户", "roles", List.of()));
        String token = (String) data(send("POST", "/api/v1/auth/login",
                map("username", "pwuser", "password", "Pw@123456"))).get("accessToken");
        assertEquals(0, json(sendAs("PUT", "/api/v1/auth/password", token,
                map("oldPassword", "Pw@123456", "newPassword", "Pw@654321"))).get("code"));
        // 新密码可登录
        assertNotNull((String) data(send("POST", "/api/v1/auth/login",
                map("username", "pwuser", "password", "Pw@654321"))).get("accessToken"));
    }
}
