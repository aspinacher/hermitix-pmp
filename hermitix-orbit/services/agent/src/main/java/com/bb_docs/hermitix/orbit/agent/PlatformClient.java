package com.bb_docs.hermitix.orbit.agent;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * 平台客户端：登录换 JWT、带令牌调接口、解统一信封。
 *
 * <p>认证完全复用平台的用户体系——执行机就是一个普通用户（管理员预建并授
 * `executor:manage`），**零新增认证机制**。令牌只缓存在内存，401 即重登（平台改密码/令牌过期
 * 后执行机自愈，不需要人工干预）。</p>
 *
 * <p>错误分两层：HTTP 非 2xx 抛 {@link AgentHttpError}；业务信封 code != 0 抛
 * {@link AgentHttpError}（带 code）。调用方按需捕获——心跳类调用失败只记日志不退出进程。</p>
 */
final class PlatformClient {

    /** HTTP 层/业务层失败：带状态码或业务码，消息面向日志 */
    static final class AgentHttpError extends RuntimeException {
        final int status;
        final int code;

        AgentHttpError(String message, int status, int code) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final AgentConfig config;
    private String token;

    PlatformClient(AgentConfig config) {
        this.config = config;
    }

    /** 登录并缓存令牌（旧的失效时也会重调本方法） */
    void login() {
        JsonNode envelope = postRaw("/api/v1/auth/login",
                Map.of("username", config.username, "password", config.password));
        String accessToken = envelope.path("data").path("accessToken").asString(null);
        if (accessToken == null || accessToken.isBlank()) {
            throw new AgentHttpError("登录响应里没有 accessToken", 200, -1);
        }
        token = accessToken;
    }

    /** POST 一个 JSON；自动登录、自动重登一次（401 换代后自愈） */
    JsonNode post(String path, Map<String, ?> body) {
        try {
            return postRaw(path, body);
        } catch (AgentHttpError error) {
            if (error.status != 401) {
                throw error;
            }
            login();
            return postRaw(path, body);
        }
    }

    /** GET（带 query 直接拼在 path 里）；401 自动重登一次 */
    JsonNode get(String path) {
        try {
            return getRaw(path);
        } catch (AgentHttpError error) {
            if (error.status != 401) {
                throw error;
            }
            login();
            return getRaw(path);
        }
    }

    /**
     * 从**绝对 URL** 拉原始字节（V2-2 大文件直取）：给的是**预签名 URL**，授权在 URL 里、
     * **不带平台令牌**，故不与 {@link #post}/{@link #get} 共用鉴权与信封解析。非 2xx 抛
     * {@link AgentHttpError}（状态码带出，便于上层判定「是否瞬时」）。
     */
    byte[] download(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMinutes(5))
                    .GET()
                    .build();
            HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new AgentHttpError("下载失败 HTTP " + response.statusCode() + "：" + url,
                        response.statusCode(), 0);
            }
            return response.body();
        } catch (AgentHttpError error) {
            throw error;
        } catch (Exception failure) {
            throw (AgentHttpError) new AgentHttpError(
                    "下载失败：" + url + "——" + failure, 0, 0).initCause(failure);
        }
    }

    private JsonNode getRaw(String path) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(config.platformUrl + path))
                    .timeout(Duration.ofSeconds(60))
                    .GET();
            if (token != null) {
                builder.header("Authorization", "Bearer " + token);
            }
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            return unwrapEnvelope(response, path);
        } catch (AgentHttpError error) {
            throw error;
        } catch (Exception failure) {
            throw (AgentHttpError) new AgentHttpError(
                    "请求失败：" + path + "——" + failure, 0, 0).initCause(failure);
        }
    }

    private JsonNode postRaw(String path, Map<String, ?> body) {
        try {
            // 注意：JDK 的 headers(String...) 要求至少一对键值，空数组直接抛
            // "wrong number of parameters"——未登录（token 为 null）时跳过 Authorization 头
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(config.platformUrl + path))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            if (token != null) {
                builder.header("Authorization", "Bearer " + token);
            }
            HttpRequest request = builder.build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return unwrapEnvelope(response, path);
        } catch (AgentHttpError error) {
            throw error;
        } catch (Exception failure) {
            throw (AgentHttpError) new AgentHttpError(
                    "请求失败：" + path + "——" + failure, 0, 0).initCause(failure);
        }
    }

    /** 校验 HTTP 状态与业务信封；失败抛 AgentHttpError */
    private JsonNode unwrapEnvelope(HttpResponse<String> response, String path) throws Exception {
        if (response.statusCode() == 401) {
            throw new AgentHttpError("未认证或会话过期：" + path, 401, 0);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new AgentHttpError("HTTP " + response.statusCode() + "：" + path, response.statusCode(), 0);
        }
        JsonNode envelope = JSON.readTree(response.body());
        int code = envelope.path("code").asInt(0);
        if (code != 0) {
            throw new AgentHttpError("业务错误 code=" + code + "："
                    + envelope.path("message").asString("") + "（" + path + "）", response.statusCode(), code);
        }
        return envelope;
    }
}
