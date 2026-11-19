package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 长度前缀协议编解码器。
 *
 * <p>协议格式：
 * <pre>
 * +----------+----------+
 * | Length(4) |          |  // 4 字节大端序长度
 * +----------+----------+
 * |                                   |
 * |           Body (Length)           |
 * |                                   |
 * +-----------------------------------+
 * </pre>
 *
 * <p>适用于简单的二进制流，无固定头部，仅通过长度分帧。
 */
public class LengthPrefixedCodec implements TcpProtocolDecoder, TcpProtocolEncoder {

    private final int maxBodyLength;
    private final int lengthFieldLength; // 1/2/4 字节
    private final boolean lengthIncludesHeader; // 长度是否包含头部自身

    public LengthPrefixedCodec(int maxBodyLength, int lengthFieldLength, boolean lengthIncludesHeader) {
        this.maxBodyLength = maxBodyLength;
        // 仅支持 1/2/4 字节长度域；非法值（如误配 3）统一回落 4——否则运行到 readLength 才抛
        // IllegalStateException，每条消息都失败且堆栈不直观（与 Iso20022Codec 的容错口径一致）。
        this.lengthFieldLength = (lengthFieldLength == 1 || lengthFieldLength == 2 || lengthFieldLength == 4)
            ? lengthFieldLength : 4;
        this.lengthIncludesHeader = lengthIncludesHeader;
    }

    public LengthPrefixedCodec() {
        this(1024 * 1024, 4, false); // 默认 4 字节长度，不包含头部
    }

    public LengthPrefixedCodec(int maxBodyLength) {
        this(maxBodyLength, 4, false);
    }

    @Override
    public String getName() {
        return "length-prefixed";
    }

    @Override
    public DecodeResult decode(ChannelHandlerContext ctx, ByteBuf in) throws Exception {
        if (in.readableBytes() < lengthFieldLength) {
            return DecodeResult.needMoreData();
        }

        in.markReaderIndex();

        // 读取长度字段
        int length = readLength(in);

        // 长度域之后正文还差多少字节：不含头时 = length；含头时 = length - 长度域字节数
        // （读长度域已把头消耗完，故此处**不再**需要跳过任何头部字节）
        int bodyLength = lengthIncludesHeader ? length - lengthFieldLength : length;
        // 上限按住 **body 长度** 判定，与 encode 对齐（否则含头时 encode 收得下、decode 却拒收）
        if (bodyLength < 0 || bodyLength > maxBodyLength) {
            in.resetReaderIndex();
            return DecodeResult.error("Invalid body length: " + length
                + "（lengthIncludesHeader=" + lengthIncludesHeader + " 时对应 body=" + bodyLength + "）");
        }

        if (in.readableBytes() < bodyLength) {
            in.resetReaderIndex();
            return DecodeResult.needMoreData();
        }

        // 读取 Body
        byte[] payload = new byte[bodyLength];
        in.readBytes(payload);

        Map<String, List<String>> headers = new HashMap<>();
        headers.put("length", Collections.singletonList(String.valueOf(length)));

        return DecodeResult.success(headers, payload);
    }

    private int readLength(ByteBuf in) {
        switch (lengthFieldLength) {
            case 1:
                return in.readUnsignedByte();
            case 2:
                return in.readUnsignedShort();
            case 4:
                return in.readInt();
            default:
                throw new IllegalStateException("Unsupported length field length: " + lengthFieldLength);
        }
    }

    @Override
    public void encode(ChannelHandlerContext ctx, ResponseContext response, ByteBuf out) throws Exception {
        byte[] payload = response.getResponseBytes();
        int length = payload != null ? payload.length : 0;

        if (length > maxBodyLength) {
            throw new IllegalArgumentException("Response body too large: " + length + " > " + maxBodyLength);
        }

        int totalLength = lengthIncludesHeader ? length + lengthFieldLength : length;

        // 写入长度字段
        switch (lengthFieldLength) {
            case 1:
                if (totalLength > 255) throw new IllegalArgumentException("Length exceeds 1 byte");
                out.writeByte(totalLength);
                break;
            case 2:
                if (totalLength > 65535) throw new IllegalArgumentException("Length exceeds 2 bytes");
                out.writeShort(totalLength);
                break;
            case 4:
                out.writeInt(totalLength);
                break;
            default:
                throw new IllegalStateException("Unsupported length field length: " + lengthFieldLength);
        }

        // 写入 Body
        if (length > 0) {
            out.writeBytes(payload);
        }
    }
}