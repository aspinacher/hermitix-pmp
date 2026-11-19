package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.util.CharsetUtil;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 分隔符协议编解码器。
 *
 * <p>协议格式：文本行协议，每行一个完整消息，以分隔符结尾。
 * <pre>
 * 消息1\n
 * 消息2\n
 * 消息3\n
 * </pre>
 *
 * <p>适用于文本协议、JSON Lines、简单调试场景。
 */
public class DelimiterCodec implements TcpProtocolDecoder, TcpProtocolEncoder {

    private final String delimiter;
    private final int maxBodyLength;
    private final boolean stripDelimiter;
    private final byte[] delimiterBytes;

    public DelimiterCodec(String delimiter, int maxBodyLength, boolean stripDelimiter) {
        if (delimiter == null || delimiter.isEmpty()) {
            // 空分隔符会让 findDelimiter 恒返回 readerIndex ⇒ 每帧解出空载荷且 readerIndex 不前进（死循环）。
            throw new IllegalArgumentException("分隔符不能为空");
        }
        this.delimiter = delimiter;
        this.maxBodyLength = maxBodyLength;
        this.stripDelimiter = stripDelimiter;
        this.delimiterBytes = delimiter.getBytes(CharsetUtil.UTF_8);
    }

    public DelimiterCodec() {
        this("\n", 1024 * 1024, true); // 默认换行符分隔
    }

    public DelimiterCodec(String delimiter) {
        this(delimiter, 1024 * 1024, true);
    }

    @Override
    public String getName() {
        return "delimiter";
    }

    @Override
    public DecodeResult decode(ChannelHandlerContext ctx, ByteBuf in) throws Exception {
        int delimiterIndex = findDelimiter(in);
        if (delimiterIndex < 0) {
            // 检查是否超过最大长度
            if (in.readableBytes() > maxBodyLength) {
                return DecodeResult.error("Line too long: " + in.readableBytes());
            }
            return DecodeResult.needMoreData();
        }

        int length = delimiterIndex - in.readerIndex();
        // stripDelimiter 为 false 时，分隔符一并纳入 payload
        if (!stripDelimiter) {
            length += delimiterBytes.length;
        }
        if (length > maxBodyLength) {
            in.readerIndex(delimiterIndex + delimiterBytes.length);
            return DecodeResult.error("Line too long: " + length);
        }

        byte[] payload = new byte[length];
        in.readBytes(payload);

        // 仅当分隔符未被纳入 payload 时才需额外跳过
        if (stripDelimiter) {
            in.skipBytes(delimiterBytes.length);
        }

        Map<String, List<String>> headers = new HashMap<>();
        headers.put("delimiter", Collections.singletonList(delimiter));

        return DecodeResult.success(headers, payload);
    }

    /**
     * 查找分隔符位置。
     */
    private int findDelimiter(ByteBuf in) {
        int readable = in.readableBytes();
        int delimLen = delimiterBytes.length;

        for (int i = 0; i <= readable - delimLen; i++) {
            boolean match = true;
            for (int j = 0; j < delimLen; j++) {
                if (in.getByte(in.readerIndex() + i + j) != delimiterBytes[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return in.readerIndex() + i;
            }
        }
        return -1;
    }

    @Override
    public void encode(ChannelHandlerContext ctx, ResponseContext response, ByteBuf out) throws Exception {
        byte[] payload = response.getResponseBytes();
        if (payload != null && payload.length > 0) {
            out.writeBytes(payload);
        }
        // 写入分隔符
        out.writeBytes(delimiterBytes);
    }
}