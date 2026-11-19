package com.bb_docs.hermitix.orbit.web;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 访问日志判定与正文 {@link AccessLog}：纯逻辑（不连库、不起 Jetty）。
 *
 * <p>钉的是「**该记的一条不落、不该记的一条不多**」：失败看信封业务码而非 HTTP 状态（业务错多为
 * HTTP 200）；未认证（1002）是预期噪音一律跳过；服务端错 WARN、其余失败 INFO；成功按采样且级别
 * 白名单收口。正文里**字段来自客户端（路径 / UA）**，必须去换行 + 截断——否则一条日志能被拆成多行
 * 喂给日志系统。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class AccessLogTests {

    private static final boolean ON = true;
    private static final boolean OFF = false;

    @Test
    void disabledLogsNothing() {
        AccessLog log = new AccessLog(OFF, "INFO", 1);

        assertFalse(log.decide(200, 0).log(), "关掉就一条不记");
        assertFalse(log.decide(500, 1007).log(), "关掉连失败也不记");
    }

    @Test
    void unauthorizedIsSkippedEvenWhenFailing() {
        AccessLog log = new AccessLog(ON, "INFO", 1);

        assertFalse(log.decide(401, 1002).log(), "未认证是预期噪音，跳过");
        assertFalse(log.decide(200, 1002).log());
    }

    @Test
    void serverErrorsAreWarned() {
        AccessLog log = new AccessLog(ON, "INFO", 1);

        assertEquals("WARN", log.decide(500, 1007).level(), "服务端错 WARN");
        assertEquals("WARN", log.decide(200, 1007).level(), "业务码 1007 即服务端错，HTTP 200 也要 WARN");
        assertEquals("WARN", log.decide(503, null).level(), "无信封但 5xx 也算服务端错");
    }

    @Test
    void businessFailuresAreInfo() {
        AccessLog log = new AccessLog(ON, "INFO", 1);

        assertEquals("INFO", log.decide(200, 1004).level(), "业务失败（HTTP 200）记 INFO");
        assertEquals("INFO", log.decide(404, null).level(), "无信封但 4xx 也算失败");
        assertEquals("INFO", log.decide(403, 1003).level(), "越权失败记 INFO");
    }

    @Test
    void successUsesConfiguredLevel() {
        assertEquals("DEBUG", new AccessLog(ON, "DEBUG", 1).decide(200, 0).level());
        assertEquals("WARN", new AccessLog(ON, "warn", 1).decide(200, 0).level(), "级别大小写不敏感");

        // 白名单外的级别回落默认，不把脏值塞给 logback
        assertEquals(AccessLog.DEFAULT_LEVEL, new AccessLog(ON, "BOGUS", 1).decide(200, 0).level());
        assertEquals(AccessLog.DEFAULT_LEVEL, new AccessLog(ON, "  ", 1).decide(200, 0).level());
    }

    @Test
    void samplingKeepsOneInN() {
        AccessLog log = new AccessLog(ON, "INFO", 3);

        int logged = 0;
        for (int i = 0; i < 6; i++) {
            if (log.decide(200, 0).log()) {
                logged++;
            }
        }

        assertEquals(2, logged, "采样 3：6 条成功里记 2 条");
    }

    @Test
    void zeroSampleLogsFailuresOnly() {
        AccessLog log = new AccessLog(ON, "INFO", 0);

        assertFalse(log.decide(200, 0).log(), "采样 <=0 不记成功");
        assertTrue(log.decide(200, 1004).log(), "失败不受采样影响");
    }

    @Test
    void lineCarriesAllFields() {
        ServerRequest request = request("POST", "/api/v1/pay/functional/defects");
        request.remoteAddress = "/10.0.0.9:5555";
        request.headers.put("user-agent", "curl/8.0");

        String line = AccessLog.line(request, Map.of("username", "alice"), 200, 1004, 42);

        assertEquals("请求 POST /api/v1/pay/functional/defects status=200 code=1004"
                + " durationMs=42 user=alice ip=/10.0.0.9:5555 ua=curl/8.0", line);
    }

    @Test
    void missingFieldsBecomeDash() {
        String line = AccessLog.line(request("GET", "/x"), null, 200, 0, 3);

        assertTrue(line.endsWith("user=- ip=- ua=-"), "匿名 / 无来源 / 无 UA 回落到「-」：" + line);
    }

    @Test
    void lineStripsNewlinesAndTruncates() {
        ServerRequest request = request("GET", "/x\r\ninjected: evil");
        request.headers.put("user-agent", "a".repeat(300) + "\n");

        String line = AccessLog.line(request, Map.of("username", "bob"), 200, 0, 1);

        assertFalse(line.contains("\n"), "正文里不能有换行（防日志注入）");
        assertTrue(line.contains("/x  injected: evil "), "换行换成空格且不丢内容：" + line);
        assertEquals(200, line.substring(line.indexOf(" ua=") + 4).length(), "UA 截断到 200 字符");
    }

    private static ServerRequest request(String method, String path) {
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        return request;
    }
}
