package com.bb_docs.hermitix.orbit.auth.sso;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * **假 LDAP 服务器**（纯 JDK socket，最小 BER/ASN.1 子集）：只认 JNDI 简单登录会发的三类操作——
 * `bindRequest`（一律成功）、`searchRequest`（回一条含邮箱属性的条目 + 完成）、`unbindRequest`（关连接）。
 *
 * <p>不校验口令、不解析过滤器——只为把 {@link LdapAuth} 的「bind 成功 → 搜邮箱」链路真跑一遍。</p>
 *
 * @author aspinacher
 * @since 2026-10-15
 */
public final class LdapTestServer implements Closeable {

    private static final int APPLICATION_BIND_REQUEST = 0x60;
    private static final int APPLICATION_SEARCH_REQUEST = 0x63;
    private static final int APPLICATION_UNBIND_REQUEST = 0x42;

    private final ServerSocket server;
    private final String email;
    private volatile boolean running = true;

    public LdapTestServer(String email) throws IOException {
        this.email = email;
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread accept = new Thread(this::acceptLoop, "fake-ldap");
        accept.setDaemon(true);
        accept.start();
    }

    public String url() {
        return "ldap://127.0.0.1:" + server.getLocalPort();
    }

    @Override
    public void close() throws IOException {
        running = false;
        server.close();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = server.accept();
                Thread worker = new Thread(() -> serve(socket));
                worker.setDaemon(true);
                worker.start();
            } catch (IOException stopped) {
                return;
            }
        }
    }

    private void serve(Socket socket) {
        try (Socket open = socket; InputStream in = open.getInputStream(); OutputStream out = open.getOutputStream()) {
            while (true) {
                byte[] message = readTlvContent(in);
                if (message == null) {
                    return;
                }
                Cursor cursor = new Cursor();
                int[] idHeader = header(message, cursor);
                int messageId = intValue(message, idHeader);
                int[] opHeader = header(message, cursor);
                switch (opHeader[0]) {
                    case APPLICATION_BIND_REQUEST -> {
                        out.write(ldapMessage(messageId, bindResponse()));
                        out.flush();
                    }
                    case APPLICATION_SEARCH_REQUEST -> {
                        out.write(ldapMessage(messageId, searchEntry()));
                        out.write(ldapMessage(messageId, searchDone()));
                        out.flush();
                    }
                    case APPLICATION_UNBIND_REQUEST -> {
                        return;
                    }
                    default -> {
                        out.write(ldapMessage(messageId, searchDone()));
                        out.flush();
                    }
                }
            }
        } catch (IOException ignored) {
            // 连接关闭
        }
    }

    // ── 报文构造 ──

    private byte[] ldapMessage(int messageId, byte[] protocolOp) {
        return ber(0x30, concat(integer(messageId), protocolOp));
    }

    /** bindResponse：resultCode=0（success）+ 空 matchedDN / diagnosticMessage。 */
    private static byte[] bindResponse() {
        return ber(0x61, concat(enumerated(0), octet(""), octet("")));
    }

    /** searchResEntry：一条含邮箱属性的条目。 */
    private byte[] searchEntry() {
        byte[] attribute = ber(0x30, concat(octet("mail"), ber(0x31, octet(email))));
        byte[] attributes = ber(0x30, attribute);
        return ber(0x64, concat(octet("uid=user,dc=example"), attributes));
    }

    /** searchResDone：resultCode=0。 */
    private static byte[] searchDone() {
        return ber(0x65, concat(enumerated(0), octet(""), octet("")));
    }

    // ── BER 基础 ──

    private static byte[] readTlvContent(InputStream in) throws IOException {
        int tag = in.read();
        if (tag < 0) {
            return null;
        }
        int length = readLength(in);
        return in.readNBytes(length);
    }

    private static int readLength(InputStream in) throws IOException {
        int first = in.read();
        if ((first & 0x80) == 0) {
            return first;
        }
        int count = first & 0x7F;
        int value = 0;
        for (int i = 0; i < count; i++) {
            value = (value << 8) | in.read();
        }
        return value;
    }

    private static int readLength(byte[] buffer, Cursor cursor) {
        int first = buffer[cursor.position++] & 0xFF;
        if ((first & 0x80) == 0) {
            return first;
        }
        int count = first & 0x7F;
        int value = 0;
        for (int i = 0; i < count; i++) {
            value = (value << 8) | (buffer[cursor.position++] & 0xFF);
        }
        return value;
    }

    /** 读一个 TLV 头，返回 `[tag, length, contentStart]`。 */
    private static int[] header(byte[] buffer, Cursor cursor) {
        int tag = buffer[cursor.position++] & 0xFF;
        int length = readLength(buffer, cursor);
        int start = cursor.position;
        cursor.position += length;
        return new int[]{tag, length, start};
    }

    private static int intValue(byte[] buffer, int[] header) {
        int value = 0;
        for (int i = 0; i < header[1]; i++) {
            value = (value << 8) | (buffer[header[2] + i] & 0xFF);
        }
        return value;
    }

    private static byte[] ber(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        writeLength(out, content.length);
        out.writeBytes(content);
        return out.toByteArray();
    }

    private static void writeLength(ByteArrayOutputStream out, int length) {
        if (length < 0x80) {
            out.write(length);
        } else if (length < 0x100) {
            out.write(0x81);
            out.write(length);
        } else {
            out.write(0x82);
            out.write((length >> 8) & 0xFF);
            out.write(length & 0xFF);
        }
    }

    private static byte[] integer(int value) {
        if (value < 0x80) {
            return ber(0x02, new byte[]{(byte) value});
        }
        return ber(0x02, new byte[]{(byte) (value >> 8), (byte) value});
    }

    private static byte[] enumerated(int value) {
        return ber(0x0A, new byte[]{(byte) value});
    }

    private static byte[] octet(String value) {
        return ber(0x04, value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    /** 简单的字节游标。 */
    private static final class Cursor {
        int position;
    }
}
