package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ISO 20022 报文编解码器（长度前缀 + XML 透传）。
 *
 * <p>银行 SWIFT/银联 ISO 20022（如 pacs.008、pacs.002）报文承载于 TCP 时
 * 常以长度前缀分帧：Length(N) + XML 报文体。本编解码器仅做分帧，
 * XML 内容整体透传给脚本，不做 XML 解析。
 *
 * <p>长度前缀字节数可配（默认 4），长度值语义（是否含长度域自身）可配 lengthIncludesHeader。
 */
public class Iso20022Codec implements TcpProtocolDecoder, TcpProtocolEncoder {

    private final int maxBodyLength;
    private final int lengthFieldLength; // 2 或 4 字节
    private final boolean lengthIncludesHeader; // 长度是否含长度域自身

    public Iso20022Codec(int maxBodyLength, int lengthFieldLength) {
        this(maxBodyLength, lengthFieldLength, false);
    }

    public Iso20022Codec(int maxBodyLength, int lengthFieldLength, boolean lengthIncludesHeader) {
        this.maxBodyLength = maxBodyLength;
        this.lengthFieldLength = (lengthFieldLength == 2 || lengthFieldLength == 4)
            ? lengthFieldLength : 4;
        this.lengthIncludesHeader = lengthIncludesHeader;
    }

    public Iso20022Codec() {
        this(CodecFactory.DEFAULT_MAX_BODY, 4);
    }

    @Override
    public String getName() {
        return "iso20022";
    }

    @Override
    public DecodeResult decode(ChannelHandlerContext ctx, ByteBuf in) throws Exception {
        if (in.readableBytes() < lengthFieldLength) {
            return DecodeResult.needMoreData();
        }

        in.markReaderIndex();

        int length = readLength(in);
        // 长度不含头时 body = length；含头时 body = length - 长度域字节数。
        // 用 **long** 做减法：length 为 0x80000000 等极值时 int 会溢出成「正数」绕过下面的 <0 守卫。
        long bodyLengthLong = (long) length - (lengthIncludesHeader ? lengthFieldLength : 0);
        // 上限按住 **body 长度** 判定，与 encode 对齐（否则含头时 encode 收得下、decode 却拒收）
        if (bodyLengthLong < 0 || bodyLengthLong > maxBodyLength) {
            in.resetReaderIndex();
            return DecodeResult.error("Invalid iso20022 length: " + length);
        }
        int bodyLength = (int) bodyLengthLong;

        if (in.readableBytes() < bodyLength) {
            in.resetReaderIndex();
            return DecodeResult.needMoreData();
        }

        // XML 报文体整体透传
        byte[] payload = new byte[bodyLength];
        in.readBytes(payload);

        Map<String, List<String>> headers = new HashMap<>();
        // 存**体长**（而非原始长度域）——脚本据它切片时才与 lengthIncludesHeader 配置无关
        headers.put("length", Collections.singletonList(String.valueOf(bodyLength)));
        // 便于脚本识别报文类型（根元素名）。真实 ISO20022 报文多以 <?xml ...?> 声明开头，
        // 须**跳过声明/注释/DOCTYPE** 再看第一个元素，否则会取到 "?xml"（此前既如此）。
        String text = new String(payload, StandardCharsets.UTF_8);
        int lt = text.indexOf('<');
        while (lt >= 0 && lt + 1 < text.length()) {
            char c = text.charAt(lt + 1);
            if (c == '?' || c == '!') {                 // XML 声明 / 注释 / DOCTYPE
                int gt = text.indexOf('>', lt);
                if (gt < 0) {
                    break;
                }
                lt = text.indexOf('<', gt + 1);
                continue;
            }
            int end = text.indexOf('>', lt);
            if (end > lt + 1) {
                // 取根**本地名**：去属性（首个空白后）、去命名空间前缀（冒号前）、去自闭合尾斜杠。
                // 否则 <ns:Document ...> 会取到前缀 "ns"、<Document/> 会取到 "Document/"。
                String inner = text.substring(lt + 1, end);
                int sp = -1;
                for (int k = 0; k < inner.length(); k++) {
                    if (Character.isWhitespace(inner.charAt(k))) {
                        sp = k;
                        break;
                    }
                }
                if (sp >= 0) {
                    inner = inner.substring(0, sp);
                }
                int ci = inner.indexOf(':');
                if (ci >= 0) {
                    inner = inner.substring(ci + 1);
                }
                if (inner.endsWith("/")) {
                    inner = inner.substring(0, inner.length() - 1);
                }
                if (!inner.isEmpty()) {
                    headers.put("messageType", Collections.singletonList(inner));
                }
            }
            break;
        }

        return DecodeResult.success(headers, payload);
    }

    private int readLength(ByteBuf in) {
        return switch (lengthFieldLength) {
            case 2 -> in.readUnsignedShort();
            case 4 -> in.readInt();
            default -> in.readInt();
        };
    }

    @Override
    public void encode(ChannelHandlerContext ctx, ResponseContext response, ByteBuf out) throws Exception {
        byte[] payload = response.getResponseBytes();
        int length = payload != null ? payload.length : 0;

        if (length > maxBodyLength) {
            throw new IllegalArgumentException("响应报文过大: " + length + " > " + maxBodyLength);
        }

        long totalLength = (long) length + (lengthIncludesHeader ? lengthFieldLength : 0);
        switch (lengthFieldLength) {
            case 2 -> {
                if (totalLength > 65535) {
                    throw new IllegalArgumentException("报文超出 2 字节长度范围: " + totalLength);
                }
                out.writeShort((int) totalLength);
            }
            default -> {
                if (totalLength > Integer.MAX_VALUE) {
                    throw new IllegalArgumentException("报文长度溢出 4 字节域: " + totalLength);
                }
                out.writeInt((int) totalLength);
            }
        }

        if (length > 0) {
            out.writeBytes(payload);
        }
    }
}