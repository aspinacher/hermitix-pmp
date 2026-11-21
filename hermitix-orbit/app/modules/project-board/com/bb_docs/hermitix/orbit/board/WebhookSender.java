package com.bb_docs.hermitix.orbit.board;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 看板 Webhook 的**真实投递**（H-15）：POST JSON 到订阅 URL，`secret` 非空时带 HMAC 签名头。
 *
 * <p>投递在**调用线程内同步**完成（走事件的同步路径），所以只**尝试一次**、超时取保守值——
 * 项目 Webhook 不该拖慢看板写入。失败也照实回，交由调用方落记录。</p>
 */
final class WebhookSender {

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private WebhookSender() {
    }

    /** 投递，返回「SUCCESS HTTP 200」或「FAILED …」这类可读说明。 */
    static String post(String url, String secret, String body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (secret != null && !secret.isEmpty()) {
            long timestamp = System.currentTimeMillis();
            builder.header("X-Hermitix-Orbit-Timestamp", String.valueOf(timestamp));
            builder.header("X-Hermitix-Orbit-Signature", "sha256=" + hex(hmac(secret, timestamp + "\n" + body)));
        }
        try {
            HttpResponse<String> response = CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                return "SUCCESS HTTP " + status;
            }
            return "FAILED HTTP " + status + "：" + clip(response.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "FAILED 投递被中断";
        } catch (Exception error) {
            return "FAILED " + error.getClass().getSimpleName()
                    + (error.getMessage() == null ? "" : "：" + error.getMessage());
        }
    }

    private static byte[] hmac(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception error) {
            throw new IllegalStateException("计算签名失败：" + error.getMessage(), error);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16));
        }
        return builder.toString();
    }

    private static String clip(String value) {
        String text = value == null ? "" : value;
        return text.length() <= 200 ? text : text.substring(0, 200) + "…";
    }
}
