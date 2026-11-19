package com.bb_docs.hermitix.orbit.notification;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通知邮件的**真实发送**（H-9）：用一个**假 SMTP 服务器**（本机 ServerSocket）把整条对话跑一遍，
 * 断言握手 / 认证 / 投递成功，且报文里含主题与正文（含 dot-stuffing）。
 *
 * <p>另把**每个环节被拒**的分支逐条钉住（{@link #startScripted} 可按环节改应答）：这些分支是**给人看的
 * 排查线索**——「认证失败 / RCPT TO 被拒」直接告诉运维是哪一步不对，而「连不上」和「没配 host」是
 * **两种不同**的失败（S-170 的教训：配置问题不能被糊成同一句）。不起网络、不依赖凭证，跑得快且确定。</p>
 *
 * @author aspinacher
 * @since 2026-10-12
 */
class SmtpMailTests {

    @Test
    void deliversOverPlainSmtpWithAuth() throws Exception {
        AtomicReference<String> captured = new AtomicReference<>();
        try (ServerSocket server = SmtpTestServer.start(captured)) {
            int port = server.getLocalPort();
            SmtpMail.Result result = SmtpMail.send(
                    Map.of("host", "127.0.0.1", "port", String.valueOf(port), "username", "u", "password", "p"),
                    "from@hermitix-orbit", List.of("qa@example.com"), "构建失败",
                    "第一行\n.这一行以点开头");
            assertTrue(result.ok(), "应投递成功，实际：" + result.detail());
            String message = captured.get();
            assertTrue(message != null && message.contains("Subject: 构建失败"), "报文应含主题");
            assertTrue(message.contains("第一行"), "报文应含正文首行");
            assertTrue(message.contains("\n..这一行以点开头"), "点开头的行应做 dot-stuffing");
        }
    }

    @Test
    void failsWithoutHost() {
        SmtpMail.Result result = SmtpMail.send(Map.of(), "from@hermitix-orbit", List.of("qa@example.com"), "x", "y");
        assertFalse(result.ok(), "没有 host 应失败");
        assertTrue(result.detail().contains("host 为空"), "内部疏漏要写明（业务上的「没配」是 PENDING 不是 FAILED）："
                + result.detail());
    }

    @Test
    void failsWithoutRecipients() throws Exception {
        try (ServerSocket server = startScripted(Map.of())) {
            SmtpMail.Result result = SmtpMail.send(
                    Map.of("host", "127.0.0.1", "port", String.valueOf(server.getLocalPort())),
                    "from@hermitix-orbit", List.of(), "x", "y");
            assertFalse(result.ok());
            assertTrue(result.detail().contains("没有收件人"), result.detail());
        }
    }

    @Test
    void unreachableServerReportsExceptionNotSuccess() throws Exception {
        int closedPort;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = probe.getLocalPort();
        }
        SmtpMail.Result result = SmtpMail.send(
                Map.of("host", "127.0.0.1", "port", String.valueOf(closedPort)),
                "from@hermitix-orbit", List.of("qa@example.com"), "x", "y");
        assertFalse(result.ok(), "连不上必须报失败（不能静默成功）");
        assertTrue(result.detail().length() > 0, "要给一句人话的线索：" + result.detail());
    }

    @Test
    void badPortFallsBackInsteadOfBlowingUp() {
        SmtpMail.Result result = SmtpMail.send(
                Map.of("host", "127.0.0.1", "port", "不是端口"),
                "from@hermitix-orbit", List.of("qa@example.com"), "x", "y");
        assertFalse(result.ok(), "端口非法回落 25，连不上 → 失败而非抛异常");
    }

    @Test
    void greetingRejectionIsReported() throws Exception {
        assertStageRejected("220", "421 服务不可用", "连接后未收到 220");
    }

    @Test
    void ehloRejectionIsReported() throws Exception {
        assertStageRejected("EHLO", "502 不认识 EHLO", "EHLO 被拒");
    }

    @Test
    void authLoginRejectionIsReported() throws Exception {
        assertStageRejected("AUTH", "504 不支持 AUTH", "AUTH LOGIN 被拒");
    }

    @Test
    void authUsernameRejectionIsReported() throws Exception {
        assertStageRejected("USER", "535 用户名不对", "用户名被拒");
    }

    @Test
    void authPasswordRejectionIsReported() throws Exception {
        assertStageRejected("PASS", "535 认证失败", "认证失败");
    }

    @Test
    void mailFromRejectionIsReported() throws Exception {
        assertStageRejected("MAIL FROM", "550 发件人被拒", "MAIL FROM 被拒");
    }

    @Test
    void rcptToRejectionIsReported() throws Exception {
        assertStageRejected("RCPT TO", "550 收件人被拒", "RCPT TO 被拒");
    }

    @Test
    void dataRejectionIsReported() throws Exception {
        assertStageRejected("DATA", "554 拒绝接收", "DATA 被拒");
    }

    @Test
    void deliveryRejectionIsReported() throws Exception {
        assertStageRejected("END", "552 超配额", "投递被拒");
    }

    @Test
    void composeStuffsLeadingDots() {
        String message = SmtpMail.compose("a@b", List.of("c@d"), "s", ".hidden\nnormal");
        assertTrue(message.contains("\r\n..hidden\r\n"), "行首单点应转义为双点");
        assertTrue(message.contains("\r\nnormal\r\n"));
        assertTrue(SmtpMail.compose("a@b", List.of("c@d"), null, null).contains("Subject: (无主题)"),
                "缺主题/正文不该崩");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    /** 让某个环节回拒绝码，断言失败提示**点名该环节**（不含混于其它失败）。 */
    private static void assertStageRejected(String stage, String reply, String expectedHint) throws Exception {
        try (ServerSocket server = startScripted(Map.of(stage, reply))) {
            SmtpMail.Result result = SmtpMail.send(
                    Map.of("host", "127.0.0.1", "port", String.valueOf(server.getLocalPort()),
                            "username", "u", "password", "p"),
                    "from@hermitix-orbit", List.of("qa@example.com"), "x", "y");
            assertFalse(result.ok(), stage + " 被拒应失败");
            assertTrue(result.detail().contains(expectedHint),
                    stage + " 的提示应含「" + expectedHint + "」，实际：" + result.detail());
        }
    }

    /**
     * 可脚本化的假 SMTP 服务器：`overrides` 按环节改应答（键＝`220` / `EHLO` / `AUTH` / `USER` / `PASS` /
     * `MAIL FROM` / `RCPT TO` / `DATA` / `END`），未覆盖的环节走正常应答。
     */
    private static ServerSocket startScripted(Map<String, String> overrides) throws Exception {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Thread thread = new Thread(() -> {
            try (Socket socket = server.accept();
                 BufferedReader in = new BufferedReader(
                         new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                 PrintWriter out = new PrintWriter(
                         new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true)) {
                out.println(reply(overrides, "220", "220 fake ESMTP"));
                String line;
                boolean authUser = false;
                boolean authPass = false;
                while ((line = in.readLine()) != null) {
                    if (line.startsWith("EHLO")) {
                        out.println(reply(overrides, "EHLO", "250 fake"));
                    } else if (line.startsWith("AUTH LOGIN")) {
                        authUser = true;
                        out.println(reply(overrides, "AUTH", "334 VXNlcm5hbWU6"));
                    } else if (authUser) {
                        authUser = false;
                        authPass = true;
                        out.println(reply(overrides, "USER", "334 UGFzc3dvcmQ6"));
                    } else if (authPass) {
                        authPass = false;
                        out.println(reply(overrides, "PASS", "235 Auth successful"));
                    } else if (line.startsWith("MAIL FROM")) {
                        out.println(reply(overrides, "MAIL FROM", "250 OK"));
                    } else if (line.startsWith("RCPT TO")) {
                        out.println(reply(overrides, "RCPT TO", "250 OK"));
                    } else if (line.equals("DATA")) {
                        out.println(reply(overrides, "DATA", "354 End data with <CR><LF>.<CR><LF>"));
                        String dataLine;
                        while ((dataLine = in.readLine()) != null && !dataLine.equals(".")) {
                            // 吃掉正文
                        }
                        out.println(reply(overrides, "END", "250 Queued"));
                    } else if (line.equals("QUIT")) {
                        out.println("221 Bye");
                        break;
                    } else {
                        out.println("250 OK");
                    }
                }
            } catch (Exception ignored) {
                // 测试收尾时连接被关掉属正常
            }
        }, "fake-smtp-scripted");
        thread.setDaemon(true);
        thread.start();
        return server;
    }

    private static String reply(Map<String, String> overrides, String stage, String fallback) {
        return overrides.getOrDefault(stage, fallback);
    }
}
