package com.bb_docs.hermitix.orbit.notification;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/**
 * **假 SMTP 服务器**（纯 JDK socket，本机回环）：吃下一段标准 SMTP 对话，把 DATA 段内容记进 `captured`。
 * 供 {@link SmtpMailTests}（直连 {@link SmtpMail}）与集成用例（走 Notifier → 渠道真实投递）共用。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
public final class SmtpTestServer {

    private SmtpTestServer() {
    }

    public static ServerSocket start(AtomicReference<String> captured) throws Exception {
        ServerSocket server = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
        Thread thread = new Thread(() -> {
            try (Socket socket = server.accept();
                 BufferedReader in = new BufferedReader(
                         new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                 PrintWriter out = new PrintWriter(
                         new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true)) {
                out.println("220 fake ESMTP");
                String line;
                boolean authUser = false;
                boolean authPass = false;
                while ((line = in.readLine()) != null) {
                    if (line.startsWith("EHLO")) {
                        out.println("250-fake");
                        out.println("250 AUTH LOGIN");
                    } else if (line.startsWith("AUTH LOGIN")) {
                        authUser = true;
                        out.println("334 VXNlcm5hbWU6");
                    } else if (authUser) {
                        authUser = false;
                        authPass = true;
                        out.println("334 UGFzc3dvcmQ6");
                    } else if (authPass) {
                        authPass = false;
                        out.println("235 Auth successful");
                    } else if (line.startsWith("MAIL FROM")) {
                        out.println("250 OK");
                    } else if (line.startsWith("RCPT TO")) {
                        out.println("250 OK");
                    } else if (line.equals("DATA")) {
                        out.println("354 End data with <CR><LF>.<CR><LF>");
                        StringBuilder data = new StringBuilder();
                        String dataLine;
                        while ((dataLine = in.readLine()) != null && !dataLine.equals(".")) {
                            data.append(dataLine).append('\n');
                        }
                        captured.set(data.toString());
                        out.println("250 Queued");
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
        }, "fake-smtp");
        thread.setDaemon(true);
        thread.start();
        return server;
    }
}
