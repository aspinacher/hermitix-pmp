package com.bb_docs.hermitix.orbit.notification;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.net.ssl.SSLSocketFactory;

/**
 * 极简 **SMTP 客户端**（H-9 余项：邮件真实发送）——纯 JDK（`Socket` / `SSLSocketFactory`），不引依赖。
 *
 * <p>支持最常见的发信路径：连接 → `EHLO` → 可选 `AUTH LOGIN` → `MAIL FROM` → `RCPT TO…` → `DATA` → `QUIT`。
 * 端口 465 或 `ssl=true` 走 **SMTPS**（隐式 TLS）；其余按明文（如需 STARTTLS，请在网关侧升级——本客户端只做隐式 TLS）。
 * 正文行首的 `.` 按 RFC 5321 做 **dot-stuffing**。</p>
 *
 * <p>用途上它只服务「通知渠道」这一条链路：把一条纯文本邮件投出去，成不成回一句人话。</p>
 */
final class SmtpMail {

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 8000;
    /** 最近一次服务端应答（单次调用内有效，故用 ThreadLocal）。 */
    private static final ThreadLocal<String> LAST = new ThreadLocal<>();

    private SmtpMail() {
    }

    /** 投递结局：ok=false 时 detail 是 SMTP 服务器的应答（便于排查）。 */
    record Result(boolean ok, String detail) {
    }

    /**
     * 发一封纯文本邮件。
     *
     * @param config host / port / username / password / ssl（取不到给默认）
     */
    static Result send(Map<String, String> config, String from, List<String> recipients,
                       String subject, String body) {
        String host = text(config.get("host"));
        if (host == null) {
            // **防御分支**：调用方（Notifier.sendEmail）已按 blank 判过「没配」，正常不会走到这里。
            // 留着是防「有人新加一条调用路径忘了判」，文案点明是内部疏漏而不是业务状态——
            // 业务上的「没配 SMTP」在 Notifier 那里是 PENDING，不是 FAILED。
            return new Result(false, "内部错误：host 为空（调用方应先按 blank 判断并返回 PENDING）");
        }
        if (recipients.isEmpty()) {
            return new Result(false, "没有收件人（to）");
        }
        int port = parseInt(config.get("port"), 25);
        boolean ssl = "true".equalsIgnoreCase(text(config.get("ssl"))) || port == 465;
        String username = text(config.get("username"));
        String password = config.get("password") == null ? "" : config.get("password");
        String sender = from == null || from.isBlank() ? (username == null ? "hermitix-orbit@localhost" : username) : from;

        try (Socket socket = ssl ? SSLSocketFactory.getDefault().createSocket() : new Socket()) {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            PrintWriter out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), false);

            String greeting = expect(in, 220);
            if (greeting == null) {
                return new Result(false, "连接后未收到 220：" + last(in));
            }
            if (!command(out, in, "EHLO hermitix-orbit", 250)) {
                return new Result(false, "EHLO 被拒：" + last(in));
            }
            if (username != null) {
                if (!command(out, in, "AUTH LOGIN", 334)) {
                    return new Result(false, "AUTH LOGIN 被拒：" + last(in));
                }
                if (!command(out, in, base64(username), 334)) {
                    return new Result(false, "用户名被拒：" + last(in));
                }
                if (!command(out, in, base64(password), 235)) {
                    return new Result(false, "认证失败：" + last(in));
                }
            }
            if (!command(out, in, "MAIL FROM:<" + sender + ">", 250)) {
                return new Result(false, "MAIL FROM 被拒：" + last(in));
            }
            for (String recipient : recipients) {
                if (!command(out, in, "RCPT TO:<" + recipient + ">", 250)) {
                    return new Result(false, "RCPT TO 被拒：" + last(in));
                }
            }
            if (!command(out, in, "DATA", 354)) {
                return new Result(false, "DATA 被拒：" + last(in));
            }
            out.print(compose(sender, recipients, subject, body));
            out.print("\r\n.\r\n");
            out.flush();
            if (expect(in, 250) == null) {
                return new Result(false, "投递被拒：" + last(in));
            }
            command(out, in, "QUIT", 221);
            return new Result(true, "已投递至 " + host + ":" + port + "（" + recipients.size() + " 个收件人）");
        } catch (Exception error) {
            return new Result(false, error.getClass().getSimpleName()
                    + (error.getMessage() == null ? "" : "：" + error.getMessage()));
        }
    }

    /** 组装 RFC 5322 报文（含最小头部），正文行首 `.` 做 dot-stuffing。 */
    static String compose(String from, List<String> to, String subject, String body) {
        StringBuilder message = new StringBuilder();
        message.append("From: ").append(from).append("\r\n");
        message.append("To: ").append(String.join(", ", to)).append("\r\n");
        message.append("Subject: ").append(subject == null ? "(无主题)" : subject).append("\r\n");
        message.append("MIME-Version: 1.0\r\n");
        message.append("Content-Type: text/plain; charset=UTF-8\r\n\r\n");
        for (String line : (body == null ? "" : body).replace("\r\n", "\n").split("\n", -1)) {
            message.append(line.startsWith(".") ? "." + line : line).append("\r\n");
        }
        return message.toString();
    }

    private static boolean command(PrintWriter out, BufferedReader in, String line, int expectCode) {
        out.print(line + "\r\n");
        out.flush();
        return expect(in, expectCode) != null;
    }

    /** 读一条（可能多行的）SMTP 应答；行号匹配返回整段，否则 null。 */
    private static String expect(BufferedReader in, int code) {
        try {
            StringBuilder whole = new StringBuilder();
            String line;
            while ((line = in.readLine()) != null) {
                whole.append(line).append('\n');
                boolean more = line.length() > 3 && line.charAt(3) == '-';
                if (!more) {
                    LAST.set(line.trim());
                    return line.startsWith(String.valueOf(code)) ? whole.toString() : null;
                }
            }
        } catch (Exception error) {
            LAST.set(error.getClass().getSimpleName());
        }
        LAST.set(LAST.get() == null ? "(无应答)" : LAST.get());
        return null;
    }

    /** 最近一次服务端应答（用于错误提示）。 */
    private static String last(BufferedReader in) {
        String reply = LAST.get();
        return reply == null ? "(无应答)" : reply;
    }

    private static String base64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static int parseInt(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
