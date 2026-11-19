package com.bb_docs.hermitix.mock.server.mq.codec;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * STOMP 1.2 帧编解码测试：
 * encode（帧→字节）与 StompFrameDecoder（字节→帧）roundTrip、
 * content-length 体边界、头转义、半包场景。
 */
class StompCodecTest {

    private static StompFrame decode(byte[] bytes) {
        var channel = new io.netty.channel.embedded.EmbeddedChannel(new StompFrameDecoder());
        channel.writeInbound(io.netty.buffer.Unpooled.wrappedBuffer(bytes));
        Object frame = channel.readInbound();
        channel.finishAndReleaseAll();
        return (StompFrame) frame;
    }

    @Test
    @DisplayName("CRLF 行尾：命令/头按 CRLF 解析")
    void crlfFrames() {
        byte[] raw = "SEND\r\ndestination:/queue/x\r\n\r\nhi\0".getBytes(StandardCharsets.UTF_8);
        StompFrame f = decode(raw);
        assertNotNull(f);
        assertEquals("SEND", f.getCommand());
        assertEquals("/queue/x", f.getHeader("destination"));
        assertEquals("hi", f.getBodyText());
    }

    @Test
    @DisplayName("工厂与取值：connected/message/error")
    void factories() {
        assertEquals("1.2", StompFrame.connected("1.2").getHeader("version"));
        assertEquals("1.2", StompFrame.connected(null).getHeader("version"), "null 版本回退默认 1.2");

        StompFrame m = StompFrame.message("/q", "mid", new byte[]{1, 2});
        assertEquals("/q", m.getHeader("destination"));
        assertEquals("mid", m.getHeader("message-id"));
        assertArrayEquals(new byte[]{1, 2}, m.getBody());

        assertNotNull(StompFrame.error(null, null).getHeader("message"), "error 消息为空时应有默认文案");
    }

    @Test
    @DisplayName("CONNECT 帧解码：命令/头解析")
    void decode_connect() {
        byte[] raw = ("CONNECT\naccept-version:1.2\nhost:stub\n\n\0")
            .getBytes(StandardCharsets.UTF_8);
        StompFrame frame = decode(raw);
        assertNotNull(frame);
        assertEquals("CONNECT", frame.getCommand());
        assertEquals("1.2", frame.getHeader("accept-version"));
        assertEquals("stub", frame.getHeader("host"));
    }

    @Test
    @DisplayName("SEND 帧 roundTrip：体与 content-length")
    void send_roundTrip() {
        StompFrame send = new StompFrame("SEND");
        send.setHeader("destination", "/queue/account.query");
        send.setHeader("reply-to", "/temp-queue/reply-1");
        send.setBody("{\"acct\":\"6222\"}".getBytes(StandardCharsets.UTF_8));

        byte[] encoded = send.encode();
        // encode 不含 content-length（Encoder 补），手动补后解码
        StompFrame decoded = decode(encoded);
        assertNotNull(decoded, "帧应可解码");
        assertEquals("SEND", decoded.getCommand());
        assertEquals("/queue/account.query", decoded.getHeader("destination"));
        assertEquals("/temp-queue/reply-1", decoded.getHeader("reply-to"));
        assertEquals("{\"acct\":\"6222\"}", decoded.getBodyText());
    }

    @Test
    @DisplayName("Encoder 补 content-length 后解码体完整")
    void encoder_contentLength() {
        var channel = new io.netty.channel.embedded.EmbeddedChannel(new StompFrameEncoder());
        StompFrame send = new StompFrame("SEND");
        send.setHeader("destination", "/queue/x");
        send.setBody("hello-body".getBytes(StandardCharsets.UTF_8));
        channel.writeOutbound(send);
        io.netty.buffer.ByteBuf out = channel.readOutbound();
        byte[] bytes = new byte[out.readableBytes()];
        out.readBytes(bytes);
        out.release();
        channel.finishAndReleaseAll();

        String text = new String(bytes, StandardCharsets.UTF_8);
        assertTrue(text.contains("content-length:10"), "应补 content-length: " + text);

        StompFrame decoded = decode(bytes);
        assertEquals("hello-body", decoded.getBodyText());
    }

    @Test
    @DisplayName("content-length 指定体长：跨 NULL 字节的体")
    void body_withContentLength() {
        byte[] body = new byte[]{0x01, 0x00, 0x02};  // 体含 NULL
        String header = "SEND\ndestination:/queue/bin\ncontent-length:" + body.length + "\n\n";
        byte[] frame = new byte[header.getBytes(StandardCharsets.UTF_8).length + body.length + 1];
        System.arraycopy(header.getBytes(StandardCharsets.UTF_8), 0, frame, 0,
            header.getBytes(StandardCharsets.UTF_8).length);
        System.arraycopy(body, 0, frame, header.getBytes(StandardCharsets.UTF_8).length, body.length);

        StompFrame decoded = decode(frame);
        assertArrayEquals(body, decoded.getBody(), "content-length 场景体应含 NULL 字节");
    }

    @Test
    @DisplayName("头转义：值含冒号与换行")
    void header_escape() {
        StompFrame frame = new StompFrame("MESSAGE");
        frame.setHeader("odd", "a:b\nc");
        frame.setBody("x".getBytes(StandardCharsets.UTF_8));
        byte[] encoded = frame.encode();

        StompFrame decoded = decode(encoded);
        assertEquals("a:b\nc", decoded.getHeader("odd"), "转义应还原");
    }

    @Test
    @DisplayName("头转义：值含 CR 往返（escape 补 \\r，与 unescape 对称）")
    void header_escape_cr() {
        StompFrame f = new StompFrame("MESSAGE");
        f.setHeader("odd", "a\rb");
        StompFrame d = decode(f.encode());
        assertEquals("a\rb", d.getHeader("odd"), "CR 应被转义并还原（此前 escape 漏了 \\r，值里的 CR 会被丢掉）");
    }

    @Test
    @DisplayName("头转义：值含反斜杠+字母（反斜杠转义后不误判为 \\n）")
    void header_escape_backslashBeforeLetter() {
        StompFrame frame = new StompFrame("MESSAGE");
        frame.setHeader("path", "a\\nb");   // 字面 a、反斜杠、n、b
        frame.setBody("x".getBytes(StandardCharsets.UTF_8));

        StompFrame decoded = decode(frame.encode());
        assertEquals("a\\nb", decoded.getHeader("path"), "反斜杠+n 不应被当成换行");
    }

    @Test
    @DisplayName("心跳：帧前导空行不影响其后真帧解码")
    void heartbeat_beforeFrame() {
        byte[] raw = ("\nCONNECT\naccept-version:1.2\nhost:stub\n\n\0")
            .getBytes(StandardCharsets.UTF_8);
        StompFrame frame = decode(raw);
        assertNotNull(frame, "心跳空行后的真帧不应被吞掉");
        assertEquals("CONNECT", frame.getCommand());
        assertEquals("1.2", frame.getHeader("accept-version"));
    }

    @Test
    @DisplayName("encode 无副作用：同一帧可安全广播给多个连接并发编码（不改帧、结果一致）")
    void encode_noSideEffect() {
        StompFrame frame = new StompFrame("MESSAGE");
        frame.setHeader("destination", "/queue/x");
        frame.setBody("hello".getBytes(StandardCharsets.UTF_8));

        byte[] first = frame.encode();
        assertNull(frame.getHeader("content-length"), "encode 不应修改帧本身");
        byte[] second = frame.encode();
        assertArrayEquals(first, second, "重复编码结果一致（无副作用）");
        assertTrue(new String(first, StandardCharsets.UTF_8).contains("content-length:5"),
            "体非空应补 content-length");
    }

    @Test
    @DisplayName("content-length:0（空体）⇒ 空体帧")
    void contentLengthZero() {
        byte[] raw = "SEND\ndestination:/q\ncontent-length:0\n\n\0".getBytes(StandardCharsets.UTF_8);
        StompFrame f = decode(raw);
        assertNotNull(f);
        assertEquals("SEND", f.getCommand());
        assertEquals(0, f.getBody().length, "空体");
    }

    @Test
    @DisplayName("体含大量换行：按 content-length 分帧，体不被当头解析")
    void bodyWithNewlines_contentLength() {
        int n = 100;
        byte[] body = new byte[n];
        java.util.Arrays.fill(body, (byte) '\n');
        byte[] header = ("SEND\ndestination:/q\ncontent-length:" + n + "\n\n")
            .getBytes(StandardCharsets.UTF_8);
        byte[] frame = new byte[header.length + n + 1];
        System.arraycopy(header, 0, frame, 0, header.length);
        System.arraycopy(body, 0, frame, header.length, n);
        frame[frame.length - 1] = 0;

        StompFrame f = decode(frame);
        assertNotNull(f);
        assertEquals("SEND", f.getCommand());
        assertEquals("/q", f.getHeader("destination"));
        assertArrayEquals(body, f.getBody(), "体应完整且不被当作头");
    }

    @Test
    @DisplayName("帧杂项：头名大小写不敏感、空体不补 content-length、setBody(null) 归一为空")
    void frameMisc() {
        StompFrame f = new StompFrame("MESSAGE");
        f.setHeader("Destination", "/q");
        assertEquals("/q", f.getHeader("destination"), "头名大小写不敏感");

        f.setBody(null);
        assertArrayEquals(new byte[0], f.getBody(), "setBody(null) 归一为空");
        String s = new String(f.encode(), StandardCharsets.UTF_8);
        assertFalse(s.contains("content-length"), "空体不应补 content-length");
        assertTrue(s.endsWith("\0"), "应有序终止符");
    }

    @Test
    @DisplayName("头行无冒号：被忽略，不影响其余头与体")
    void malformedHeaderLineIgnored() {
        byte[] raw = "SEND\ndestination:/q\nBADLINE-NO-COLON\n\nhi\0".getBytes(StandardCharsets.UTF_8);
        StompFrame f = decode(raw);
        assertNotNull(f);
        assertEquals("SEND", f.getCommand());
        assertEquals("/q", f.getHeader("destination"), "合法头应解析");
        assertNull(f.getHeader("BADLINE-NO-COLON"), "无冒号的行不应成为头");
        assertEquals("hi", f.getBodyText());
    }

    @Test
    @DisplayName("content-length 帧缺 NULL 终止符 ⇒ 报错（不误吞下一帧首字节）")
    void contentLengthMissingNull() {
        StompFrameDecoder d = new StompFrameDecoder();
        byte[] raw = "SEND\ndestination:/q\ncontent-length:2\n\nhiX".getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class,
            () -> d.decode(null, io.netty.buffer.Unpooled.wrappedBuffer(raw), new java.util.ArrayList<>()));
    }

    @Test
    @DisplayName("非法 content-length ⇒ 报错（不静默降级为按 NULL 分帧）")
    void invalidContentLength() {
        StompFrameDecoder d = new StompFrameDecoder();
        byte[] raw = "SEND\ndestination:/q\ncontent-length:abc\n\nhi\0".getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class,
            () -> d.decode(null, io.netty.buffer.Unpooled.wrappedBuffer(raw), new java.util.ArrayList<>()));
    }

    @Test
    @DisplayName("Declared content-length 超上限：解码即报错，不死等/不无界缓冲")
    void oversizeContentLength_rejected() {
        StompFrameDecoder decoder = new StompFrameDecoder();
        byte[] raw = ("SEND\ndestination:/q\ncontent-length:99999999999\n\n")
            .getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class,
            () -> decoder.decode(null, io.netty.buffer.Unpooled.wrappedBuffer(raw),
                new java.util.ArrayList<>()));
    }

    @Test
    @DisplayName("粘包：一个缓冲含两帧 ⇒ 依次解出两帧")
    void twoFramesInOneBuffer() {
        var channel = new io.netty.channel.embedded.EmbeddedChannel(new StompFrameDecoder());
        byte[] two = ("CONNECT\nhost:h\n\n\0" + "SEND\ndestination:/q\n\nhi\0")
            .getBytes(StandardCharsets.UTF_8);
        channel.writeInbound(io.netty.buffer.Unpooled.wrappedBuffer(two));

        Object f1 = channel.readInbound();
        Object f2 = channel.readInbound();
        assertNotNull(f1, "应解出第一帧");
        assertNotNull(f2, "同缓冲的第二帧也应解出");
        assertEquals("CONNECT", ((StompFrame) f1).getCommand());
        assertEquals("SEND", ((StompFrame) f2).getCommand());
        assertEquals("hi", ((StompFrame) f2).getBodyText());
        channel.finishAndReleaseAll();
    }

    @Test
    @DisplayName("半包：帧未完整时不出帧")
    void partialFrame_noEmit() {
        var channel = new io.netty.channel.embedded.EmbeddedChannel(new StompFrameDecoder());
        byte[] half = "SEND\ndestination:/queue/x\n\npartial-bo".getBytes(StandardCharsets.UTF_8);
        channel.writeInbound(io.netty.buffer.Unpooled.wrappedBuffer(half));
        assertNull(channel.readInbound(), "半包不应出帧");
        // 补齐终止符
        channel.writeInbound(io.netty.buffer.Unpooled.wrappedBuffer(new byte[]{'d', 'y', 0}));
        Object frame = channel.readInbound();
        assertNotNull(frame, "补齐后应出帧");
        assertEquals("partial-body", ((StompFrame) frame).getBodyText());
        channel.finishAndReleaseAll();
    }

    @Test
    @DisplayName("NULL 早于头块结束 ⇒ 帧结构畸形报错（不让 readerIndex 退回头块中间）")
    void nullBeforeHeaderEnd() {
        StompFrameDecoder d = new StompFrameDecoder();
        byte[] raw = new byte[]{'A', 0, 'B', '\n', '\n', 'C', 0};   // NULL 落在头块结束之前
        assertThrows(IllegalStateException.class,
            () -> d.decode(null, io.netty.buffer.Unpooled.wrappedBuffer(raw), new java.util.ArrayList<>()));
    }

    @Test
    @DisplayName("content-length 为负 ⇒ 报错")
    void negativeContentLength() {
        StompFrameDecoder d = new StompFrameDecoder();
        byte[] raw = "SEND\ndestination:/q\ncontent-length:-1\n\n\0".getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class,
            () -> d.decode(null, io.netty.buffer.Unpooled.wrappedBuffer(raw), new java.util.ArrayList<>()));
    }

    @Test
    @DisplayName("未成帧却堆积超上限 ⇒ 报错（防无界缓冲）")
    void bufferBudgetExceeded() {
        StompFrameDecoder d = new StompFrameDecoder();
        int n = 8 * 1024 * 1024 + 65536 + 16;   // MAX_FRAME + 头部余量 + 一点
        byte[] raw = new byte[n];
        java.util.Arrays.fill(raw, (byte) 'x');  // 无换行、无终止符 ⇒ 永不成为完整帧
        assertThrows(IllegalStateException.class,
            () -> d.decode(null, io.netty.buffer.Unpooled.wrappedBuffer(raw), new java.util.ArrayList<>()));
    }

    @Test
    @DisplayName("仅心跳空行：不出帧、不报错")
    void onlyHeartbeats_noFrame() {
        assertNull(decode("\n\n\r\n".getBytes(StandardCharsets.UTF_8)), "全是心跳空行不应出帧");
    }

    @Test
    @DisplayName("头块未齐（有空行前无空行）⇒ 不出帧")
    void headerIncomplete_noFrame() {
        assertNull(decode("SEND\ndestination:/q".getBytes(StandardCharsets.UTF_8)),
            "无空行（头块未结束）不应出帧");
    }

    @Test
    @DisplayName("content-length 体未齐（含 NULL 前）⇒ 不出帧")
    void contentLengthBodyIncomplete_noFrame() {
        assertNull(decode("SEND\ndestination:/q\ncontent-length:5\n\nab".getBytes(StandardCharsets.UTF_8)),
            "声明的体未收齐不应出帧");
    }

    @Test
    @DisplayName("encode：已显式声明 content-length 时不重复补")
    void encodeKeepsExistingContentLength() {
        StompFrame f = new StompFrame("SEND");
        f.setHeader("destination", "/q");
        f.setHeader("content-length", "3");
        f.setBody("abc".getBytes(StandardCharsets.UTF_8));
        String s = new String(f.encode(), StandardCharsets.UTF_8);
        assertEquals(1, s.split("content-length", -1).length - 1, "应只有一个 content-length: " + s);
    }

    @Test
    @DisplayName("encode：头值为 null ⇒ 转义为空串（不 NPE）")
    void encodeNullHeaderValue() {
        StompFrame f = new StompFrame("SEND");
        f.setHeader("X", null);
        String s = new String(f.encode(), StandardCharsets.UTF_8);
        assertTrue(s.contains("X:\n"), "null 头值应转义为空: " + s);
    }

    @Test
    @DisplayName("反转义：未知转义 \\q ⇒ 取其后字符（不丢）")
    void unescapeUnknownEscape() {
        StompFrame f = decode("SEND\nX:a\\qb\n\n\0".getBytes(StandardCharsets.UTF_8));
        assertNotNull(f);
        assertEquals("aqb", f.getHeader("X"), "未知转义应取其后字符");
    }
}