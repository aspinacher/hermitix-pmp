package com.bb_docs.hermitix.orbit.auth.sso;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OAuth2 授权码流的**后两步**（{@link OAuthClient}）：换令牌 + 取用户信息。
 *
 * <p>这两步跑在真 HTTP 上，所以用 JDK 自带 {@code HttpServer} 起一个**桩**（同 {@code WebhookSenderTests} 的路子）：
 * 桩把请求体与头**记下来**，好让断言能钉住「换成 2xx 了但表单没按 form-encoded 拼」这类错。
 * 单测里不引 mock 框架——真正要验的是**发出去的请求长什么样**与**各家返回包怎么剥**。</p>
 *
 * <p>两条被厂商形态逼出来的分支是重点：令牌可能在顶层、也可能塞在 {@code data} 里（飞书 v2）；
 * 用户信息同理——**顶层没有 `sub` 时才摊平 `data`**（有 `sub` 说明本就是 OIDC 裸返回，别多此一举），
 * 摊平时同键 **data 优先**、顶层只补 data 缺的键。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class OAuthClientTests {

    /** 换令牌：form-encoded POST，令牌取顶层字段。顺带钉住空 clientId/secret/redirectUri 不炸。 */
    @Test
    void exchangeCodePostsFormAndReadsTopLevelToken() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        Map<String, String> headers = new ConcurrentHashMap<>();
        HttpServer server = stub(200, "{\"access_token\":\"tok-1\"}", body, headers);
        try {
            String token = OAuthClient.exchangeCode(base(server) + "/token", "cid", "sec ret", "co de",
                    "https://sp.example/cb");
            assertEquals("tok-1", token);

            String form = body.get();
            assertTrue(form.contains("grant_type=authorization_code"), "必须带授权码流：" + form);
            assertTrue(form.contains("code=co+de") || form.contains("code=co%20de"), "code 要 URL 编码：" + form);
            assertTrue(form.contains("client_id=cid"), form);
            assertTrue(form.contains("client_secret=sec+ret") || form.contains("client_secret=sec%20ret"), form);
            assertTrue(form.contains("redirect_uri=https%3A%2F%2Fsp.example%2Fcb"), "redirect_uri 要整体编码：" + form);
            assertTrue(headers.get("content-type").contains("application/x-www-form-urlencoded"));
            assertTrue(headers.get("accept").contains("application/json"), "GitHub 默认回 form，靠 Accept 要回 JSON");

            // 空 clientId / secret / redirectUri 走 `== null ? "" :` 兜底，不该抛
            assertEquals("tok-1", OAuthClient.exchangeCode(base(server) + "/token", null, null, "c", null));
        } finally {
            server.stop(0);
        }
    }

    /** 少数实现把令牌塞在 `data` 里（飞书 v2）——顶层取不到时要往里找一层。 */
    @Test
    void exchangeCodeReadsTokenInsideDataWrapper() throws Exception {
        HttpServer server = stub(200, "{\"data\":{\"access_token\":\"tok-nested\"}}", null, null);
        try {
            assertEquals("tok-nested", OAuthClient.exchangeCode(base(server) + "/token", "c", "s", "code", "r"));
        } finally {
            server.stop(0);
        }
    }

    /** 非 2xx 与连不上都回 null（调用处据此报错），不许抛出。 */
    @Test
    void exchangeCodeReturnsNullOnHttpErrorAndUnreachable() throws Exception {
        HttpServer server = stub(500, "boom", null, null);
        try {
            assertNull(OAuthClient.exchangeCode(base(server) + "/token", "c", "s", "code", "r"));
        } finally {
            server.stop(0);
        }
        assertNull(OAuthClient.exchangeCode("http://127.0.0.1:1/token", "c", "s", "code", "r"),
                "端口 1 连不上应回 null 而不是抛");
    }

    /** 用户信息：`data` 包装要摊平；同键时 **data 的值优先**，顶层只补 data 缺的键。 */
    @Test
    void userinfoMergesDataWrapperAndLetsDataWin() throws Exception {
        Map<String, String> headers = new ConcurrentHashMap<>();
        HttpServer server = stub(200,
                "{\"data\":{\"id\":\"u1\",\"openid\":\"o1\",\"k\":\"fromData\"},\"k\":\"fromTop\",\"extra\":\"e\"}",
                null, headers);
        try {
            Map<String, Object> info = OAuthClient.userinfo(base(server) + "/me", "at-1");
            assertEquals("u1", info.get("id"), "data 里的字段要摊到顶层");
            assertEquals("o1", info.get("openid"));
            assertEquals("fromData", info.get("k"), "同键时 data 优先（顶层只补 data 没有的键）");
            assertEquals("e", info.get("extra"), "顶层独有的键要并进来");
            assertTrue(headers.get("authorization").contains("Bearer at-1"), "要带 Bearer：" + headers);
            assertTrue(headers.get("accept").contains("application/json"));
        } finally {
            server.stop(0);
        }
    }

    /** 没有 `data` 包装（或顶层已有 `sub`）时原样返回，不做多余摊平。 */
    @Test
    void userinfoReturnsPlainBodyWhenNoWrapperOrSubPresent() throws Exception {
        HttpServer plain = stub(200, "{\"sub\":\"s1\",\"email\":\"a@b.c\"}", null, null);
        HttpServer wrappedWithSub = stub(200, "{\"data\":{\"id\":\"u2\"},\"sub\":\"s2\"}", null, null);
        try {
            assertEquals("s1", OAuthClient.userinfo(base(plain) + "/me", "t").get("sub"));
            // 顶层已有 sub → 不摊平，data 里的 id 不会冒上来
            Map<String, Object> kept = OAuthClient.userinfo(base(wrappedWithSub) + "/me", "t");
            assertEquals("s2", kept.get("sub"));
            assertNull(kept.get("id"), "有顶层 sub 时不摊平 data");
        } finally {
            plain.stop(0);
            wrappedWithSub.stop(0);
        }
    }

    /** 空 URL 与 4xx 都回 null——不能因为「配置没填全」就把登录流程炸在这。 */
    @Test
    void userinfoRejectsBlankUrlAndNon2xx() throws Exception {
        assertNull(OAuthClient.userinfo(null, "t"));
        assertNull(OAuthClient.userinfo("", "t"));

        HttpServer server = stub(401, "{\"error\":\"bad_token\"}", null, null);
        try {
            assertNull(OAuthClient.userinfo(base(server) + "/me", "t"));
        } finally {
            server.stop(0);
        }
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static String base(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** 桩：把请求体与头记进传入的容器（传 null 则不记），再按给定状态码回一段正文。 */
    private static HttpServer stub(int status, String body, AtomicReference<String> bodyOut,
                                   Map<String, String> headersOut) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/", exchange -> {
            if (bodyOut != null) {
                bodyOut.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            }
            if (headersOut != null) {
                exchange.getRequestHeaders().forEach((key, values) ->
                        headersOut.put(key.toLowerCase(), String.join(",", values)));
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }
}
