package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 银联 ISO 8583 透传编解码器。
 *
 * <p>仅做报文分帧：4 字节头 = 2 字节长度 + 2 字节 TPDU，报文体整体透传给脚本，
 * 不做域级解析（域解析版见 {@link Iso8583Codec}）。
 *
 * <p>报文格式：
 * <pre>
 * +------------+------------+---------------------------+
 * | Length(2B) |  TPDU(2B)  |        Body (Length-2)    |
 * +------------+------------+---------------------------+
 * </pre>
 *
 * <p>长度字段语义：多数实现中长度值包含长度字段自身之后的全部字节（TPDU + Body），
 * 即 {@code Length = 2 + Body.length}；部分规范长度不含 TPDU，通过 {@code lengthBias} 修正：
 * {@code bodyLen = Length - 2 - lengthBias}。
 */
public class Iso8583RawCodec implements TcpProtocolDecoder, TcpProtocolEncoder {

    private final int maxBodyLength;
    /** 长度修正值：Length 字段额外扣除的字节数（默认 0，银联常见 +2）。 */
    private final int lengthBias;

    public Iso8583RawCodec(int maxBodyLength, int lengthBias) {
        this.maxBodyLength = maxBodyLength;
        this.lengthBias = lengthBias;
    }

    public Iso8583RawCodec() {
        this(CodecFactory.DEFAULT_MAX_BODY, 0);
    }

    @Override
    public String getName() {
        return "iso8583-raw";
    }

    @Override
    public DecodeResult decode(ChannelHandlerContext ctx, ByteBuf in) throws Exception {
        if (in.readableBytes() < 4) {
            return DecodeResult.needMoreData();
        }

        in.markReaderIndex();

        int length = in.readUnsignedShort();
        int bodyLen = length - 2 - lengthBias;
        if (bodyLen < 0 || bodyLen > maxBodyLength) {
            in.resetReaderIndex();
            return DecodeResult.error("Invalid iso8583-raw length: " + length);
        }

        if (in.readableBytes() < 2 + bodyLen) {
            in.resetReaderIndex();
            return DecodeResult.needMoreData();
        }

        // TPDU（2 字节）
        int tpdu = in.readUnsignedShort();

        // Body 整体透传
        byte[] payload = new byte[bodyLen];
        in.readBytes(payload);

        Map<String, List<String>> headers = new HashMap<>();
        headers.put("length", Collections.singletonList(String.valueOf(length)));
        headers.put("tpdu", Collections.singletonList(String.format("%04X", tpdu)));

        return DecodeResult.success(headers, payload);
    }

    @Override
    public void encode(ChannelHandlerContext ctx, ResponseContext response, ByteBuf out) throws Exception {
        byte[] payload = response.getResponseBytes();
        int bodyLen = payload != null ? payload.length : 0;

        if (bodyLen > maxBodyLength) {
            throw new IllegalArgumentException("响应报文过大: " + bodyLen + " > " + maxBodyLength);
        }
        // 2 字节长度域上限 65535：超出会回绕，对端按错误长度分帧——明确报错
        if (2 + bodyLen + lengthBias > 0xFFFF) {
            throw new IllegalArgumentException("8583-raw 报文超出 2 字节长度域: " + (2 + bodyLen + lengthBias));
        }

        // 响应 TPDU 默认 0（脚本可通过响应头 tpdu 指定）
        String tpduHex = response.getHeaders().getOrDefault("tpdu", "0000");
        int tpdu = Integer.parseInt(tpduHex, 16) & 0xFFFF;

        out.writeShort(2 + bodyLen + lengthBias); // Length
        out.writeShort(tpdu);                     // TPDU
        if (bodyLen > 0) {
            out.writeBytes(payload);              // Body 原样
        }
    }
}