package com.bb_docs.hermitix.mock.server.mq.codec;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * STOMP 帧解码器：从字节流按 NULL 终止符切分帧，解析命令/头部/体。
 * content-length 头存在时按长度读体，否则读至 NULL。
 */
public class StompFrameDecoder extends ByteToMessageDecoder {

    private static final int MAX_FRAME = 8 * 1024 * 1024;

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        // STOMP 心跳 = 单个 EOL（\n 或 \r\n）；先丢弃，否则会被当成「空命令行」，
        // 使紧随其后的真帧被算作空命令而整帧吞掉。
        while (in.isReadable()) {
            byte b = in.getByte(in.readerIndex());
            if (b == '\n' || b == '\r') {
                in.readByte();
            } else {
                break;
            }
        }
        if (!in.isReadable()) {
            return;
        }

        // 帧终止符位置（无 content-length 时体的边界）
        int terminatorIdx = in.indexOf(in.readerIndex(), in.writerIndex(), StompFrame.FRAME_TERMINATOR);
        int eol = in.indexOf(in.readerIndex(), in.writerIndex(), (byte) '\n');
        if (eol < 0) {
            checkBufferBudget(in);   // 命令行未齐
            return;
        }
        int blank = findHeaderEnd(in, in.readerIndex());
        if (blank < 0) {
            checkBufferBudget(in);   // 头块未齐
            return;
        }
        String headerBlock = in.toString(in.readerIndex(), blank - in.readerIndex(), StandardCharsets.UTF_8);
        long contentLength = parseContentLength(headerBlock);
        // 声明的体长即超上限 ⇒ 立即失败（同时也挡住 (int) 强转溢出为负）
        if (contentLength > MAX_FRAME) {
            throw new IllegalStateException("STOMP content-length 超过上限: " + contentLength);
        }

        int bodyStart = blank + 1;
        int frameEnd;
        if (contentLength >= 0) {
            frameEnd = bodyStart + (int) contentLength;
            if (frameEnd + 1 > in.writerIndex()) {
                checkBufferBudget(in);   // 体未齐（还需 NULL 终止符）
                return;
            }
            // 声明的体以 NULL 终止——**校验**它：否则会盲目跳过一字节、吃掉下一帧的首字节（帧错位）
            if (in.getByte(frameEnd) != StompFrame.FRAME_TERMINATOR) {
                throw new IllegalStateException("STOMP content-length 帧缺少 NULL 终止符");
            }
        } else {
            if (terminatorIdx < 0) {
                checkBufferBudget(in);   // 体未齐
                return;
            }
            frameEnd = terminatorIdx;
        }
        if (frameEnd < bodyStart) {
            // NULL 出现在头块结束之前等畸形：frameEnd 落到头块里 → 空体 + readerIndex 回退到头块中间
            throw new IllegalStateException("STOMP 帧结构畸形（NULL 早于头块结束）");
        }
        if (frameEnd - in.readerIndex() > MAX_FRAME + 65536) {
            // 整帧上限留出头部余量（frameEnd 含头块字节），与缓冲上限一致——
            // 否则 content-length==MAX_FRAME 的贴边合法帧会被误判过大
            throw new IllegalStateException("STOMP 帧过大: " + (frameEnd - in.readerIndex()));
        }

        // 切出完整帧：**只把头块解成字符串**（此前含整个 body，最大 8MB → 巨量字符串/GC 峰值），
        // body 单独按字节读取。
        byte[] body = contentLength >= 0
            ? readBody(in, bodyStart, bodyStart + (int) contentLength)
            : readBody(in, bodyStart, frameEnd);
        in.readerIndex(frameEnd + 1); // 跳过 NULL 终止符

        StompFrame frame = parseFrame(headerBlock, body);
        if (frame != null) {
            out.add(frame);
        }
    }

    /** 缓冲上限：还没拼出完整帧却已堆积超限 ⇒ 判异常（防无界缓冲）。
     *  **仅在「帧未齐」路径调用**——否则一次读里已含完整帧 + 一段大分片时，会在解出完整帧前误杀整个缓冲。 */
    private void checkBufferBudget(ByteBuf in) {
        if (in.readableBytes() > MAX_FRAME + 65536) {
            throw new IllegalStateException("STOMP 输入缓冲超过上限（未见完整帧）: " + in.readableBytes());
        }
    }

    /** 找头块结束（空行）位置，未齐返回 -1。 */
    private static int findHeaderEnd(ByteBuf in, int start) {
        int idx = start;
        while (true) {
            int eol = in.indexOf(idx, in.writerIndex(), (byte) '\n');
            if (eol < 0) {
                return -1;
            }
            int lineLen = eol - idx;
            if (lineLen == 0 || (lineLen == 1 && in.getByte(idx) == '\r')) {
                return eol; // 空行 = 头块结束
            }
            idx = eol + 1;
        }
    }

    private static long parseContentLength(String headerBlock) {
        for (String line : headerBlock.split("\n")) {
            String trimmed = line.replace("\r", "");
            if (trimmed.toLowerCase().startsWith("content-length:")) {
                String v = trimmed.substring("content-length:".length()).trim();
                long n;
                try {
                    n = Long.parseLong(v);
                } catch (NumberFormatException e) {
                    // 声明了 content-length 却非法（abc/溢出）：**明确失败**，别静默降级成按 NULL 分帧
                    // （体含 0x00 时会被错误截断）
                    throw new IllegalStateException("STOMP content-length 非法: " + v);
                }
                if (n < 0) {
                    throw new IllegalStateException("STOMP content-length 为负: " + n);
                }
                return n;
            }
        }
        return -1;
    }

    private static byte[] readBody(ByteBuf in, int start, int end) {
        int len = Math.max(0, end - start);
        byte[] body = new byte[len];
        in.getBytes(start, body, 0, len);
        return body;
    }

    /** 解析命令 + 头部行。 */
    private static StompFrame parseFrame(String headerText, byte[] body) {
        String[] lines = headerText.split("\n");
        if (lines.length == 0 || lines[0].isBlank()) {
            return null;
        }
        String command = lines[0].trim().replace("\r", "");
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].replace("\r", "");
            if (line.isEmpty()) {
                break; // 头块结束
            }
            int colon = line.indexOf(':');
            if (colon > 0) {
                headers.put(line.substring(0, colon), line.substring(colon + 1));
            }
        }
        return StompFrame.parse(command, headers, body);
    }
}
