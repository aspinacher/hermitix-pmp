package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 银联 ISO 8583 位图域解析编解码器。
 *
 * <p>报文格式：4 字节头（2 长度 + 2 TPDU）+ 消息类型(4 字符) + 位图(8 或 16 字节)
 * + 按**域规格表**解析的数据域。
 *
 * <p>域规格表（M06）：默认为**内置银联表**（{@link #defaultFields()}）；
 * 可经 codec 配置 {@code config.fields} 整表替换（银联/收单/自建变体各自一套域集）：
 * <pre>{@code
 * codec:
 *   type: iso8583
 *   config:
 *     fields:
 *       2:  {type: n, varLen: 2}      # n=数字 b=二进制(HEX) a=字母；varLen: 2=LLVAR 3=LLLVAR（缺省 0=定长）
 *       3:  {type: n, fixedLen: 6}
 *       55: {type: b, varLen: 3}
 * }</pre>
 * 配置非法（type 未知 / 定长缺长度 / 域号越界）在**建 codec 时抛错**（fail-fast），
 * 不静默回落默认表——否则报文会解析错位，比拒绝启动糟得多。
 *
 * <p>decode 后的约定：
 * <ul>
 *   <li>headers: {@code tpdu} / {@code msgType} / {@code bitmap} / {@code field2}...{@code field128}
 *       （域 N 的值，二进制域为 HEX 字符串）</li>
 *   <li>payload: 完整的去除 4 字节头之后的报文体（msgType+位图+域数据），
 *       便于脚本需要原始字节时使用</li>
 * </ul>
 *
 * <p>encode 时从响应 headers 重建报文：取 {@code msgType} 与 {@code fieldN}（存在的域按规格写出）。
 */
public class Iso8583Codec implements TcpProtocolDecoder, TcpProtocolEncoder {

    /** 域规格：{@code type}（0=n 数字 1=b 二进制(HEX) 2=a 字母）、{@code fixedLen}（定长字节数，变长时忽略）、
     *  {@code varLen}（0=定长 2=LLVAR 3=LLLVAR）。 */
    public record FieldSpec(int type, int fixedLen, int varLen) {
    }

    private final int maxBodyLength;
    private final int lengthBias;
    /** 域规格表：域号 -> 规格（实例字段——每个 codec 实例可带自己的域集，M06）。 */
    private final Map<Integer, FieldSpec> fields;

    public Iso8583Codec(int maxBodyLength, int lengthBias) {
        this(maxBodyLength, lengthBias, null);
    }

    /** @param customFields 自定义域表；null = 用内置银联默认表。 */
    public Iso8583Codec(int maxBodyLength, int lengthBias, Map<Integer, FieldSpec> customFields) {
        this.maxBodyLength = maxBodyLength;
        this.lengthBias = lengthBias;
        this.fields = customFields != null ? Map.copyOf(customFields) : defaultFields();
    }

    public Iso8583Codec() {
        this(CodecFactory.DEFAULT_MAX_BODY, 0);
    }

    @Override
    public String getName() {
        return "iso8583";
    }

    /**
     * 内置银联/8583 默认域表（未配置 {@code config.fields} 时使用）。
     * 类型：n=数字 b=二进制(HEX) a=字母；变长位数 2=LLVAR 3=LLLVAR。
     */
    static Map<Integer, FieldSpec> defaultFields() {
        Map<Integer, FieldSpec> f = new LinkedHashMap<>();
        f.put(2, new FieldSpec(0, -1, 2));   // 主账号 LLVAR
        f.put(3, new FieldSpec(0, 6, 0));    // 处理码 定长6
        f.put(4, new FieldSpec(0, 12, 0));   // 交易金额 定长12
        f.put(7, new FieldSpec(0, 10, 0));   // 传输时间 定长10
        f.put(11, new FieldSpec(0, 6, 0));   // 系统跟踪号 定长6
        f.put(12, new FieldSpec(0, 6, 0));   // 本地时间 定长6
        f.put(13, new FieldSpec(0, 4, 0));   // 本地日期 定长4
        f.put(14, new FieldSpec(0, 4, 0));   // 有效期 定长4
        f.put(22, new FieldSpec(0, 3, 0));   // 服务点条件 定长3
        f.put(25, new FieldSpec(0, 2, 0));   // 服务点条件码 定长2
        f.put(32, new FieldSpec(0, -1, 2));  // 受理机构 LLVAR
        f.put(35, new FieldSpec(2, -1, 2));  // 2 磁道 LLVAR
        f.put(36, new FieldSpec(2, -1, 3));  // 3 磁道 LLLVAR
        f.put(37, new FieldSpec(2, 12, 0));  // 检索参考号 定长12
        f.put(38, new FieldSpec(2, 6, 0));   // 授权码 定长6
        f.put(39, new FieldSpec(2, 2, 0));   // 应答码 定长2
        f.put(41, new FieldSpec(2, 8, 0));   // 受卡终端 定长8
        f.put(42, new FieldSpec(2, 15, 0));  // 受卡方代码 定长15
        f.put(44, new FieldSpec(2, -1, 2));  // 附加应答 LLVAR
        f.put(48, new FieldSpec(2, -1, 3));  // 附加数据 LLLVAR
        f.put(49, new FieldSpec(0, 3, 0));   // 交易货币 定长3
        f.put(52, new FieldSpec(1, 8, 0));   // PIN 二进制定长8（HEX）
        f.put(53, new FieldSpec(1, 16, 0));  // 安全控制 二进制定长16（HEX）
        f.put(54, new FieldSpec(2, -1, 3));  // 附加金额 LLLVAR
        f.put(55, new FieldSpec(1, -1, 3));  // IC 数据 LLLVAR（HEX）
        f.put(60, new FieldSpec(2, -1, 3));  // 60 自定义 LLLVAR
        f.put(62, new FieldSpec(2, -1, 3));  // 62 自定义 LLLVAR
        f.put(63, new FieldSpec(2, -1, 3));  // 63 自定义 LLLVAR
        f.put(64, new FieldSpec(1, 8, 0));   // MAC 二进制定长8（HEX）
        f.put(70, new FieldSpec(0, 3, 0));   // 网络管理 定长3
        f.put(100, new FieldSpec(0, -1, 2)); // 受理机构 LLVAR
        f.put(102, new FieldSpec(0, -1, 2)); // 账户1 LLVAR
        f.put(103, new FieldSpec(0, -1, 2)); // 账户2 LLVAR
        f.put(128, new FieldSpec(1, 8, 0));  // MAC2 二进制定长8（HEX）
        return Collections.unmodifiableMap(f);
    }

    @Override
    public DecodeResult decode(ChannelHandlerContext ctx, ByteBuf in) throws Exception {
        // 4 字节头 + 4 字节消息类型 + 至少 8 字节位图
        if (in.readableBytes() < 4 + 4 + 8) {
            return DecodeResult.needMoreData();
        }

        in.markReaderIndex();

        int length = in.readUnsignedShort();
        int tpdu = in.readUnsignedShort();
        int bodyLen = length - 2 - lengthBias;
        if (bodyLen < 4 + 8 || bodyLen > maxBodyLength) {
            in.resetReaderIndex();
            return DecodeResult.error("Invalid iso8583 length: " + length);
        }

        if (in.readableBytes() < bodyLen) {
            in.resetReaderIndex();
            return DecodeResult.needMoreData();
        }

        // 读取完整报文体（msgType + 位图 + 域数据）
        byte[] body = new byte[bodyLen];
        in.readBytes(body);

        try {
            return parseBody(tpdu, body);
        } catch (Exception e) {
            in.resetReaderIndex();
            return DecodeResult.error("解析 iso8583 报文失败: " + e.getMessage());
        }
    }

    /** 解析报文体：msgType(4 字节) + 位图 + 域数据。 */
    private DecodeResult parseBody(int tpdu, byte[] body) {
        // 消息类型：4 字节数字（如 0100）
        String msgType = new String(body, 0, 4, StandardCharsets.US_ASCII);

        // 位图：第 1 字节最高位为 1 表示存在第二位图（共 16 字节），否则 8 字节
        boolean extended = (body[4] & 0x80) != 0;
        int bitmapLen = extended ? 16 : 8;
        if (4 + bitmapLen > body.length) {
            throw new IllegalArgumentException("声明次位图但报文体不足（" + body.length + " 字节）");
        }
        byte[] bitmap = new byte[bitmapLen];
        System.arraycopy(body, 4, bitmap, 0, bitmapLen);

        Map<String, List<String>> headers = new HashMap<>();
        headers.put("tpdu", Collections.singletonList(String.format("%04X", tpdu)));
        headers.put("msgType", Collections.singletonList(msgType));
        headers.put("bitmap", Collections.singletonList(bytesToHex(bitmap)));

        // 逐域解析
        int pos = 4 + bitmapLen;
        for (int field = 2; field <= 128; field++) {
            if (!fieldPresent(bitmap, field)) {
                continue;
            }
            FieldSpec spec = fields.get(field);
            if (spec == null) {
                // 未定义域：**无法继续定界**——此前把剩余字节整段塞进该域并停止，会**静默吞掉**
                // 后续域的数据、把脏数据伪装成正常解析（T-6）。改为**明确失败**。
                throw new IllegalArgumentException(
                    "遇到未定义域 " + field + "（无法定界，剩余 " + (body.length - pos) + " 字节）");
            }
            int type = spec.type();
            int len = spec.fixedLen();
            int varLen = spec.varLen();

            int dataLen;
            if (varLen > 0) {
                String lenStr = new String(body, pos, varLen, StandardCharsets.US_ASCII);
                dataLen = Integer.parseInt(lenStr);
                pos += varLen;
            } else {
                dataLen = len;
            }

            if (pos + dataLen > body.length) {
                throw new IllegalArgumentException("域 " + field + " 数据越界");
            }

            String value;
            if (type == 1) {
                // 二进制域转 HEX
                byte[] fieldBytes = new byte[dataLen];
                System.arraycopy(body, pos, fieldBytes, 0, dataLen);
                value = bytesToHex(fieldBytes);
            } else {
                value = new String(body, pos, dataLen, StandardCharsets.US_ASCII);
            }
            headers.put("field" + field, Collections.singletonList(value));
            pos += dataLen;
        }

        // 位图声明的域都解析完却仍有剩余字节 ⇒ 报文与位图不一致（尾部脏数据）——明确失败，别悄悄吞掉（T-6）。
        if (pos != body.length) {
            throw new IllegalArgumentException(
                "位图与报文不一致：解析完声明域后仍有 " + (body.length - pos) + " 字节未消费");
        }

        return DecodeResult.success(headers, body);
    }

    /** 位图第 N 位是否置位（N 从 1 开始，域 65-128 位于第二位图）。 */
    static boolean fieldPresent(byte[] bitmap, int field) {
        int idx = field - 1;
        int byteIdx = idx / 8;
        if (byteIdx >= bitmap.length) {
            return false;
        }
        return (bitmap[byteIdx] & (0x80 >> (idx % 8))) != 0;
    }

    @Override
    public void encode(ChannelHandlerContext ctx, ResponseContext response, ByteBuf out) throws Exception {
        Map<String, String> respHeaders = response.getHeaders();
        String msgType = respHeaders.getOrDefault("msgType", "0110");

        // 重建位图：响应头里有**非 null** 值的 fieldN 才声明该域。
        // （不能只按 containsKey：脚本把某域置 null 时位图会置位、数据却跳过 → 位图与报文体错位、后续域整体串位。）
        List<Integer> present = new ArrayList<>();
        for (int field = 2; field <= 128; field++) {
            if (respHeaders.get("field" + field) != null) {
                present.add(field);
            }
        }
        boolean extended = present.stream().anyMatch(f -> f > 64);
        byte[] bitmap = new byte[extended ? 16 : 8];
        if (extended) {
            // 域 1（首位图第 1 位）是「存在次位图」的指示位（ISO 8583 约定）——
            // 缺了它，对端按首位图高半字节判定会说没有次位图，域 ≥65 的报文整体错位。
            setBitmapBit(bitmap, 1);
        }
        for (int field : present) {
            setBitmapBit(bitmap, field);
        }

        // 按字节构建报文体：msgType(ASCII) + 位图(原始字节) + 各域数据。
        // 二进制域(type=1)在脚本里是 **HEX 字符串**，须转回原始字节且长度前缀按**字节数**（与 decode 对称）。
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        if (msgType.length() != 4) {
            throw new IllegalArgumentException("msgType 须为 4 字符（消息类型，如 0110）: " + msgType);
        }
        buf.writeBytes(msgType.getBytes(StandardCharsets.US_ASCII));
        buf.writeBytes(bitmap);
        for (int field : present) {
            FieldSpec spec = fields.get(field);
            String value = respHeaders.get("field" + field);
            if (spec == null) {
                throw new IllegalArgumentException("未定义的域 " + field + "，无法编码");
            }
            if (value == null) {
                continue;
            }
            byte[] data = spec.type() == 1
                ? hexToBytes(value)                       // 二进制域：HEX → 原始字节
                : value.getBytes(StandardCharsets.US_ASCII);
            int varLen = spec.varLen();
            if (varLen == 2) {
                if (data.length > 99) {
                    throw new IllegalArgumentException("域 " + field + " 长度 " + data.length + " 超出 LLVAR（≤99）");
                }
                buf.writeBytes(String.format(Locale.ROOT, "%02d", data.length)
                    .getBytes(StandardCharsets.US_ASCII));
            } else if (varLen == 3) {
                if (data.length > 999) {
                    throw new IllegalArgumentException("域 " + field + " 长度 " + data.length + " 超出 LLLVAR（≤999）");
                }
                buf.writeBytes(String.format(Locale.ROOT, "%03d", data.length)
                    .getBytes(StandardCharsets.US_ASCII));
            } else {
                // 定长域：必须与规格长度一致——否则位图声明 N 字节、报文只写 M≠N 字节，从该域起整体错位，
                // 连本 codec 自己的 decode 都解不开（decode 处处严格校验，此处此前是缺口）。
                int fixedLen = spec.fixedLen();
                if (fixedLen > 0 && data.length != fixedLen) {
                    throw new IllegalArgumentException("域 " + field + " 定长 " + fixedLen + "，实际 "
                        + data.length + " 字节（位图与报文会不一致）");
                }
            }
            buf.writeBytes(data);
        }

        byte[] bodyBytes = buf.toByteArray();
        if (bodyBytes.length > maxBodyLength) {
            throw new IllegalArgumentException("响应报文过大: " + bodyBytes.length);
        }
        // 2 字节长度域上限 65535：超出会按低 16 位回绕，对端按错误长度分帧——明确报错而非静默截断
        if (2 + bodyBytes.length + lengthBias > 0xFFFF) {
            throw new IllegalArgumentException("8583 报文超出 2 字节长度域: " + (2 + bodyBytes.length + lengthBias));
        }

        String tpduHex = respHeaders.getOrDefault("tpdu", "0000");
        int tpdu;
        try {
            tpdu = Integer.parseInt(tpduHex.trim(), 16) & 0xFFFF;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("tpdu 头须为十六进制（如 0001）: " + tpduHex);
        }

        out.writeShort(2 + bodyBytes.length + lengthBias);
        out.writeShort(tpdu);
        out.writeBytes(bodyBytes);
    }

    /** 置位图第 N 位。 */
    static void setBitmapBit(byte[] bitmap, int field) {
        int idx = field - 1;
        bitmap[idx / 8] |= (byte) (0x80 >> (idx % 8));
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02X", b));
        }
        return sb.toString();
    }

    /** HEX 字符串 → 字节数组（二进制域编码用）。奇数长度或非 HEX 抛 IllegalArgumentException。 */
    private static byte[] hexToBytes(String hex) {
        String h = hex.trim();
        if ((h.length() & 1) != 0) {
            throw new IllegalArgumentException("二进制域须为偶数长度的 HEX 字符串: " + hex);
        }
        byte[] bytes = new byte[h.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            try {
                bytes[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
            } catch (NumberFormatException e) {
                // 非 HEX（含内部空格等）：给一致的 IllegalArgumentException，别让 NumberFormatException 逃逸
                throw new IllegalArgumentException("二进制域须为 HEX 字符串: " + hex);
            }
        }
        return bytes;
    }
}
