package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SWIFT MT（FIN）块结构编解码器（M02，《12-模拟完备性与多领域扩展方案》）。
 *
 * <p>分帧：长度前缀（对齐 {@link Iso20022Codec} 的模式——长度域 + 报文文本）。
 * 报文由块组成：{@code {1:...} Basic Header、{2:...} Application Header、{4:...} Text}
 * （{3:}/{5:} 可选；块内为 SWIFT 字符集，不含大括号，故块以「下一个 {」或「}」定界即可）。
 *
 * <p>decode 后的 headers 契约：
 * <ul>
 *   <li>{@code basicHeader} / {@code appHeader}：{1:}/{2:} 块原文内容</li>
 *   <li>{@code messageType}：从 {2:} 提取（如 I103 → "103"）；{@code direction}：I/O</li>
 *   <li>{@code sender} / {@code receiver}：{1:} 去 F01 后前 12 字符 LT 地址 / {2:} 方向后 12 字符</li>
 *   <li>{@code fieldOrder}：text 块字段出现顺序（逗号分隔 TAG）——编码据此保序重建
 *       （响应头 Map 无序，脚本可覆盖此头自定义顺序）</li>
 *   <li>{@code field20} / {@code field32A}...：text 块 {@code :TAG:} 字段内容；
 *       **续行以 \n 连接**（MT 续行语义：同一字段的多行）</li>
 *   <li>payload：报文原文（UTF-8）</li>
 * </ul>
 *
 * <p>encode：由 headers 重建——fieldN 按 {@code fieldOrder}（缺省 TAG 字典序）拼 {4:} 块；
 * basicHeader/appHeader 缺省时按 msgType/direction/receiver 合成合理默认。
 * 结构非法（缺 {4:}、大括号不配对）⇒ **明确失败**（T-6 语义，不透传脏报文）。
 *
 * <p>边界（诚实记录）：字段级校验（MT103/202/940 各自的字段集/格式）第一版**不做**——
 * 先透传所有 {@code :TAG:} 字段；CHK/MAC 校验不验（挡板定位）。
 */
public class SwiftMtCodec implements TcpProtocolDecoder, TcpProtocolEncoder {

    private final int maxBodyLength;
    private final int lengthFieldLength;
    /** 字段级校验（M02 后补）：true = decode 后按消息型校验必备字段/格式（违例明确失败）。 */
    private final boolean validate;

    public SwiftMtCodec(int maxBodyLength, int lengthFieldLength, boolean validate) {
        this.maxBodyLength = maxBodyLength;
        this.lengthFieldLength = lengthFieldLength == 2 ? 2 : 4;   // 2/4 之外按 4（fail-safe 回主流）
        this.validate = validate;
    }

    public SwiftMtCodec(int maxBodyLength, int lengthFieldLength) {
        this(maxBodyLength, lengthFieldLength, true);   // 缺省开校验（G3 语义层的价值所在）
    }

    public SwiftMtCodec(int maxBodyLength) {
        this(maxBodyLength, 4);
    }

    public SwiftMtCodec() {
        this(CodecFactory.DEFAULT_MAX_BODY, 4);
    }

    @Override
    public String getName() {
        return "swift-mt";
    }

    @Override
    public DecodeResult decode(ChannelHandlerContext ctx, ByteBuf in) {
        int prefixLen = lengthFieldLength;
        if (in.readableBytes() < prefixLen) {
            return DecodeResult.needMoreData();
        }
        in.markReaderIndex();
        int length = prefixLen == 2 ? in.readUnsignedShort() : in.readInt();
        if (length < 0 || length > maxBodyLength) {
            in.resetReaderIndex();
            return DecodeResult.error("Invalid swift-mt length: " + length);
        }
        if (in.readableBytes() < length) {
            in.resetReaderIndex();
            return DecodeResult.needMoreData();
        }
        byte[] body = new byte[length];
        in.readBytes(body);
        String text = new String(body, StandardCharsets.UTF_8);

        try {
            return parseBlocks(text);
        } catch (Exception e) {
            in.resetReaderIndex();
            return DecodeResult.error("解析 swift-mt 失败: " + e.getMessage());
        }
    }

    /** 解析块结构：{1:}{2:}{3:}{4:}{5:}——块内容不含大括号，至下一个 { 或 }。 */
    private DecodeResult parseBlocks(String text) {
        Map<String, List<String>> headers = new HashMap<>();
        Map<String, String> blocks = new LinkedHashMap<>();
        int i = 0;
        while (i < text.length()) {
            int open = text.indexOf('{', i);
            if (open < 0) {
                // 块外残留非空白内容 ⇒ 结构脏
                if (!text.substring(i).isBlank()) {
                    return DecodeResult.error("swift-mt 块结构非法（块外残留内容，位置 " + i + "）");
                }
                break;
            }
            int colon = text.indexOf(':', open);
            if (colon < 0 || colon - open > 3 || !text.substring(open + 1, colon).matches("\\d")) {
                return DecodeResult.error("swift-mt 块头非法（应为 {N:，位置 " + open + "）");
            }
            String tag = text.substring(open + 1, colon);
            int close = text.indexOf('}', colon);
            if (close < 0) {
                return DecodeResult.error("swift-mt 块 " + tag + " 未闭合（缺 }）");
            }
            blocks.put(tag, text.substring(colon + 1, close));
            i = close + 1;
        }

        if (!blocks.containsKey("4")) {
            return DecodeResult.error("swift-mt 缺 {4:} Text Block（非完整 FIN 报文）");
        }

        String basic = blocks.get("1");
        String app = blocks.get("2");
        if (basic != null) {
            headers.put("basicHeader", Collections.singletonList(basic));
            // Basic Header 内容形如 F01 + 12 字符 LT 地址 + 会话/序号——sender 取 LT 地址
            if (basic.startsWith("F01") && basic.length() >= 15) {
                headers.put("sender", Collections.singletonList(basic.substring(3, 15)));
            }
        }
        if (app != null) {
            headers.put("appHeader", Collections.singletonList(app));
            // Application Header：I/O + 3 位消息类型 + 对方地址 + 其余
            String dir = app.substring(0, 1);
            headers.put("direction", Collections.singletonList(dir));
            String rest = app.substring(1);
            String type = firstDigits(rest);
            if (type != null) {
                headers.put("messageType", Collections.singletonList(type));
            }
            if (rest.length() >= 13) {
                headers.put("receiver", Collections.singletonList(rest.substring(3, 15)));
            }
        }
        if (blocks.containsKey("3")) {
            headers.put("userHeader", Collections.singletonList(blocks.get("3")));
        }

        // Text block：:TAG: 字段 + 续行（\n 连接）
        List<String> order = new ArrayList<>();
        parseText(blocks.get("4"), headers, order);
        if (!order.isEmpty()) {
            headers.put("fieldOrder", Collections.singletonList(String.join(",", order)));
        }

        // 字段级校验（M02 后补）：**仅入站（I）报文**按消息型校验必备字段组/高频格式——
        // 挡板应答（O 方向）的字段完整性由用户自定，不按完整 MT 要求（联调应答常只回部分字段）
        if (validate && "I".equals(headers.containsKey("direction")
                ? headers.get("direction").get(0) : null)) {
            String mt = headers.containsKey("messageType")
                ? headers.get("messageType").get(0) : null;
            Map<String, String> fields = new LinkedHashMap<>();
            for (String tag : order) {
                List<String> v = headers.get("field" + tag);
                if (v != null && !v.isEmpty()) {
                    fields.put(tag, v.get(0));
                }
            }
            List<String> violations = SwiftMtValidator.validate(mt, fields);
            if (!violations.isEmpty()) {
                throw new IllegalArgumentException("swift-mt 字段校验未通过（MT" + mt + "）: "
                    + String.join("; ", violations));
            }
        }
        return DecodeResult.success(headers, text.getBytes(StandardCharsets.UTF_8));
    }

    /** 解析 {4:} 正文：以 {@code :TAG:} 开头的行为新字段，否则为上一字段的续行（\n 连接）。 */
    private static void parseText(String textBlock, Map<String, List<String>> headers, List<String> order) {
        String[] lines = textBlock.replace("\r\n", "\n").split("\n", -1);
        String currentTag = null;
        StringBuilder current = new StringBuilder();
        for (String line : lines) {
            if (line.startsWith(":")) {
                flush(currentTag, current, headers, order);
                int colon = line.indexOf(':', 1);
                if (colon <= 1) {
                    throw new IllegalArgumentException("text 块字段行非法（应为 :TAG:）: " + line);
                }
                currentTag = line.substring(1, colon);
                current.append(line, colon + 1, line.length());
            } else if (currentTag != null) {
                if ("-".equals(line.trim())) {
                    flush(currentTag, current, headers, order);   // 末字段先落（结束符不是续行）
                    return;
                }
                current.append('\n').append(line);   // 续行：同一字段的多行，\n 连接
            } else if (!line.isBlank() && !"-".equals(line.trim())) {
                // "-": SWIFT text 块的结束符（-\n}），忽略
                throw new IllegalArgumentException("text 块在首个字段前出现非字段行: " + line);
            }
        }
        flush(currentTag, current, headers, order);
    }

    private static void flush(String tag, StringBuilder content,
                              Map<String, List<String>> headers, List<String> order) {
        if (tag != null) {
            headers.put("field" + tag, Collections.singletonList(content.toString()));
            order.add(tag);
        }
        content.setLength(0);
    }

    private static String firstDigits(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (Character.isDigit(c)) {
                sb.append(c);
            } else {
                break;
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    @Override
    public void encode(ChannelHandlerContext ctx, ResponseContext response, ByteBuf out) {
        Map<String, String> h = response.getHeaders();
        String msgType = h.getOrDefault("msgType", "103");
        String direction = h.getOrDefault("direction", "I");
        String basic = h.getOrDefault("basicHeader", "F01UNKNXXXX0000000000");
        String app = h.getOrDefault("appHeader", direction + msgType + "UNKNXXXX0000N");
        String userHeader = h.get("userHeader");   // {3:} 可选

        StringBuilder text = new StringBuilder();
        List<String> order = new ArrayList<>();
        String orderHdr = h.get("fieldOrder");
        if (orderHdr != null && !orderHdr.isBlank()) {
            for (String tag : orderHdr.split(",")) {
                String v = h.get("field" + tag.trim());
                if (v != null) {
                    order.add(tag.trim());
                }
            }
        } else {
            // 无 fieldOrder（脚本自写）：按 TAG 字典序（确定性）
            h.keySet().stream().filter(k -> k.startsWith("field") && k.length() > 5)
                .map(k -> k.substring(5)).sorted()
                .forEach(tag -> {
                    if (h.get("field" + tag) != null) {
                        order.add(tag);
                    }
                });
        }
        for (String tag : order) {
            text.append(':').append(tag).append(':').append(h.get("field" + tag)).append('\n');
        }
        if (text.isEmpty()) {
            throw new IllegalArgumentException("swift-mt 编码缺字段（响应头里没有任何 fieldN）");
        }

        // 块号显式写回（decode 存的是块**内容**，重建须补回 1:/2:/3: 块头）
        String message = "{1:" + basic + "}"
            + "{2:" + app + "}"
            + (userHeader != null ? "{3:" + userHeader + "}" : "")
            + "{4:\n" + text + "}";
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        if (body.length > maxBodyLength) {
            throw new IllegalArgumentException("swift-mt 报文过大: " + body.length);
        }
        if (lengthFieldLength == 2 && body.length > 0xFFFF) {
            throw new IllegalArgumentException("swift-mt 报文超出 2 字节长度域: " + body.length);
        }
        if (lengthFieldLength == 2) {
            out.writeShort(body.length);
        } else {
            out.writeInt(body.length);
        }
        out.writeBytes(body);
    }
}
