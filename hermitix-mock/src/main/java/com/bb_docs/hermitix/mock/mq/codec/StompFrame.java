package com.bb_docs.hermitix.mock.server.mq.codec;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * STOMP 1.2 帧：命令 + 头部 + 体，以 NULL 字节（\0）结束。
 *
 * <p>客户端命令：CONNECT / SEND / SUBSCRIBE / UNSUBSCRIBE / DISCONNECT
 * 服务端命令：CONNECTED / MESSAGE / ERROR / RECEIPT
 */
public class StompFrame {

    public static final byte FRAME_TERMINATOR = 0;

    private final String command;
    private final Map<String, String> headers = new LinkedHashMap<>();
    private byte[] body = new byte[0];

    public StompFrame(String command) {
        this.command = command;
    }

    public static StompFrame connected(String version) {
        StompFrame frame = new StompFrame("CONNECTED");
        frame.headers.put("version", version != null ? version : "1.2");
        return frame;
    }

    public static StompFrame message(String destination, String messageId, byte[] body) {
        StompFrame frame = new StompFrame("MESSAGE");
        frame.headers.put("destination", destination);
        frame.headers.put("message-id", messageId);
        if (body != null) {
            frame.body = body;
        }
        return frame;
    }

    public static StompFrame receipt(String receiptId) {
        StompFrame frame = new StompFrame("RECEIPT");
        frame.headers.put("receipt-id", receiptId);
        return frame;
    }

    public static StompFrame error(String message, byte[] body) {
        StompFrame frame = new StompFrame("ERROR");
        frame.headers.put("message", message != null ? message : "处理失败");
        if (body != null) {
            frame.body = body;
        }
        return frame;
    }

    public String getCommand() {
        return command;
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    public String getHeader(String name) {
        // STOMP 1.2 头名大小写不敏感
        for (var e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    public StompFrame setHeader(String name, String value) {
        headers.put(name, value);
        return this;
    }

    public byte[] getBody() {
        return body;
    }

    public void setBody(byte[] body) {
        this.body = body != null ? body : new byte[0];
    }

    public String getBodyText() {
        return new String(body, StandardCharsets.UTF_8);
    }

    /** 编码为 STOMP 帧（命令\n 头\n\n 体 \0），转义头部中的 \n 与 :。
     *
     * <p>体非空且未显式声明 {@code content-length} 时补一个；**不修改帧本身**——
     * 同一帧可能被广播给多个订阅连接，各自事件线程并发编码，改共享状态会串。
     */
    public byte[] encode() {
        StringBuilder sb = new StringBuilder(command).append('\n');
        boolean hasContentLength = false;
        for (var e : headers.entrySet()) {
            if ("content-length".equalsIgnoreCase(e.getKey())) {
                hasContentLength = true;
            }
            sb.append(escape(e.getKey())).append(':').append(escape(e.getValue())).append('\n');
        }
        if (!hasContentLength && body.length > 0) {
            sb.append("content-length:").append(body.length).append('\n');
        }
        sb.append('\n');
        byte[] head = sb.toString().getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[head.length + body.length + 1];
        System.arraycopy(head, 0, out, 0, head.length);
        System.arraycopy(body, 0, out, head.length, body.length);
        out[out.length - 1] = FRAME_TERMINATOR;
        return out;
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        // STOMP 1.2 头值须转义 \ \n \r :（此前漏了 \r，与 unescape 不对称 → 头值里的 CR 原样上线、
        // 严格客户端按 CRLF/行切分时会提前断行）
        return value.replace("\\", "\\\\").replace("\n", "\\n")
            .replace("\r", "\\r").replace(":", "\\c");
    }

    /** 反转义：单次从左到右扫描（顺序三连 replace 会把 `\\` + `n` 误读成换行）。 */
    private static String unescape(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                char next = value.charAt(++i);
                switch (next) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 'c' -> sb.append(':');
                    case '\\' -> sb.append('\\');
                    default -> sb.append(next);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 从原始行解析帧（除 CONNECT 外均为 STOMP 1.2 规范的 \\n 行头格式）。 */
    static StompFrame parse(String command, Map<String, String> headers, byte[] body) {
        StompFrame frame = new StompFrame(command);
        headers.forEach((k, v) -> frame.headers.put(unescape(k), unescape(v)));
        frame.body = body;
        return frame;
    }
}