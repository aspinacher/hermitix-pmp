package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 固定头部 + Body 协议编解码器。
 *
 * <p>协议格式：
 * <pre>
 * +----------+----------+----------+----------+
 * | Magic(2) | Version(1) | MsgType(1) | Length(4) |  // 固定 8 字节头部
 * +----------+----------+----------+----------+
 * |                                   |
 * |           Body (Length)           |
 * |                                   |
 * +-----------------------------------+
 * </pre>
 *
 * <p>头部字段说明：
 * <ul>
 *   <li>Magic: 固定 0xAA 0x55 (标识协议)</li>
 *   <li>Version: 协议版本 (当前 1)</li>
 *   <li>MsgType: 消息类型/命令字 (用于路由)</li>
 *   <li>Length: Body 长度 (大端序, 4 字节)</li>
 * </ul>
 */
public class FixedHeaderCodec implements TcpProtocolDecoder, TcpProtocolEncoder {

    public static final short MAGIC = (short) 0xAA55;
    public static final byte VERSION = 1;
    public static final int HEADER_SIZE = 8; // 2 + 1 + 1 + 4

    private final int maxBodyLength;

    public FixedHeaderCodec(int maxBodyLength) {
        this.maxBodyLength = maxBodyLength;
    }

    public FixedHeaderCodec() {
        this(1024 * 1024); // 默认 1MB
    }

    @Override
    public String getName() {
        return "fixed-header";
    }

    @Override
    public DecodeResult decode(ChannelHandlerContext ctx, ByteBuf in) throws Exception {
        // 检查是否有足够的头部数据
        if (in.readableBytes() < HEADER_SIZE) {
            return DecodeResult.needMoreData();
        }

        // 标记读取位置，以便回退
        in.markReaderIndex();

        // 读取 Magic
        short magic = in.readShort();
        if (magic != MAGIC) {
            in.resetReaderIndex();
            // 尝试寻找下一个 Magic
            return findNextMagic(in);
        }

        // 读取 Version
        byte version = in.readByte();
        if (version != VERSION) {
            in.resetReaderIndex();
            return DecodeResult.error("Unsupported protocol version: " + version);
        }

        // 读取 MsgType
        byte msgType = in.readByte();

        // 读取 Length (大端序)
        int length = in.readInt();
        if (length < 0 || length > maxBodyLength) {
            in.resetReaderIndex();
            return DecodeResult.error("Invalid body length: " + length);
        }

        // 检查 Body 是否完整
        if (in.readableBytes() < length) {
            in.resetReaderIndex();
            return DecodeResult.needMoreData();
        }

        // 读取 Body
        byte[] payload = new byte[length];
        in.readBytes(payload);

        // 构建头部 Map
        Map<String, List<String>> headers = new HashMap<>();
        headers.put("magic", Collections.singletonList(String.format("0x%04X", magic)));
        headers.put("version", Collections.singletonList(String.valueOf(version & 0xFF)));
        headers.put("msgType", Collections.singletonList(String.valueOf(msgType & 0xFF)));
        headers.put("cmdId", Collections.singletonList(String.valueOf(msgType & 0xFF))); // 别名，用于路由
        headers.put("length", Collections.singletonList(String.valueOf(length)));

        return DecodeResult.success(headers, payload);
    }

    /**
     * 寻找下一个 Magic 字节，用于错误恢复。
     */
    private DecodeResult findNextMagic(ByteBuf in) {
        for (int i = 0; i < in.readableBytes() - 1; i++) {
            if (in.getShort(in.readerIndex() + i) == MAGIC) {
                in.readerIndex(in.readerIndex() + i);
                return DecodeResult.needMoreData();
            }
        }
        // 没找到 Magic，跳过所有数据
        in.readerIndex(in.writerIndex());
        return DecodeResult.error("Magic not found, stream corrupted");
    }

    @Override
    public void encode(ChannelHandlerContext ctx, ResponseContext response, ByteBuf out) throws Exception {
        byte[] payload = response.getResponseBytes();
        int length = payload != null ? payload.length : 0;

        if (length > maxBodyLength) {
            throw new IllegalArgumentException("Response body too large: " + length + " > " + maxBodyLength);
        }

        // 写入固定头部
        out.writeShort(MAGIC);           // Magic
        out.writeByte(VERSION);          // Version
        out.writeByte(responseMsgType(response));   // MsgType（响应头给了就用，否则 0；见 T-3）
        out.writeInt(length);            // Length (大端序)

        // 写入 Body
        if (length > 0) {
            out.writeBytes(payload);
        }
    }

    /**
     * 响应头里的 {@code msgType}（其次 {@code cmdId}）低 8 位；未给或非法则 0（T-3）。
     *
     * <p>此前响应 MsgType **恒为 0**，应答报文头与请求不对应、失真；现允许脚本经
     * {@code response.setHeader("msgType", "100")}（十进制或 {@code 0x..} 均可）覆盖。
     */
    private static byte responseMsgType(ResponseContext response) {
        Map<String, String> h = response.getHeaders();
        String v = h.get("msgType");
        if (v == null || v.isBlank()) {
            v = h.get("cmdId");
        }
        if (v == null || v.isBlank()) {
            return 0;
        }
        try {
            return (byte) (Integer.decode(v.trim()) & 0xFF);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}