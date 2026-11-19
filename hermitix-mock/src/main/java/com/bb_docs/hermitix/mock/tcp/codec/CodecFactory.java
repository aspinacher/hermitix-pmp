package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.config.ConfigLoader;

import java.util.Locale;
import java.util.Map;

/**
 * 编解码器工厂。
 * 根据类型名称与参数创建对应的编解码器实例（同一实例同时实现解码与编码接口）。
 *
 * <p>支持的类型：
 * <ul>
 *   <li>{@code fixed-header}    — 固定头部（Magic/Version/MsgType/Length）+ Body</li>
 *   <li>{@code length-prefixed} — 长度前缀分帧</li>
 *   <li>{@code delimiter}       — 分隔符文本协议</li>
 *   <li>{@code iso8583-raw}     — 银联 8583 四字节头拆包，报文体整体透传（不做域解析）</li>
 *   <li>{@code iso8583}         — 银联 8583 位图 + 域解析</li>
 *   <li>{@code iso20022}        — ISO 20022 报文（长度前缀 + XML 透传）</li>
 * </ul>
 */
public final class CodecFactory {

    private CodecFactory() {
    }

    /** 默认报文上限（1MB）。 */
    static final int DEFAULT_MAX_BODY = 1024 * 1024;

    /**
     * 按类型与参数创建编解码器。
     *
     * @param type   编解码器类型名（小写不敏感），null 时默认 fixed-header
     * @param config 参数表（可为 null）
     * @return 编解码器实例
     * @throws IllegalArgumentException 类型未知
     */
    public static TcpProtocolDecoder create(String type, Map<String, Object> config) {
        Map<String, Object> cfg = config != null ? config : Map.of();
        String t = type != null ? type.toLowerCase(Locale.ROOT) : "fixed-header";

        switch (t) {
            case "fixed-header":
                return new FixedHeaderCodec(getInt(cfg, "maxBodyLength", DEFAULT_MAX_BODY));
            case "length-prefixed":
                return new LengthPrefixedCodec(
                    getInt(cfg, "maxBodyLength", DEFAULT_MAX_BODY),
                    getInt(cfg, "lengthFieldLength", 4),
                    getBoolean(cfg, "lengthIncludesHeader", false));
            case "delimiter":
                return new DelimiterCodec(
                    getString(cfg, "delimiter", "\n"),
                    getInt(cfg, "maxBodyLength", DEFAULT_MAX_BODY),
                    getBoolean(cfg, "stripDelimiter", true));
            case "iso8583-raw":
                return new Iso8583RawCodec(
                    getInt(cfg, "maxBodyLength", DEFAULT_MAX_BODY),
                    getInt(cfg, "lengthBias", 0));
            case "iso8583":
                return new Iso8583Codec(
                    getInt(cfg, "maxBodyLength", DEFAULT_MAX_BODY),
                    getInt(cfg, "lengthBias", 0),
                    parseIso8583Fields(cfg.get("fields")));
            case "iso20022":
                return new Iso20022Codec(
                    getInt(cfg, "maxBodyLength", DEFAULT_MAX_BODY),
                    getInt(cfg, "lengthFieldLength", 4),
                    getBoolean(cfg, "lengthIncludesHeader", false));
            case "swift-mt":
                return new SwiftMtCodec(
                    getInt(cfg, "maxBodyLength", DEFAULT_MAX_BODY),
                    getInt(cfg, "lengthFieldLength", 4),
                    getBoolean(cfg, "validate", true));
            case "modbus-tcp":
                return new ModbusTcpCodec(getInt(cfg, "maxBodyLength", DEFAULT_MAX_BODY));
            default:
                // 带上合法名单——用户按驼峰直觉写 fixedHeader 时，报错只给「未知」无从纠正
                throw new IllegalArgumentException("未知编解码器类型: " + type
                    + "（合法值: fixed-header / length-prefixed / delimiter / iso8583-raw / iso8583 / iso20022 / swift-mt / modbus-tcp，"
                    + "kebab-case 小写）");
        }
    }

    /** switch 模式匹配（JDK 21）：与 ConfigLoader.getInt 同一口径。 */
    static int getInt(Map<String, Object> map, String key, int defaultValue) {
        return switch (map.get(key)) {
            case null -> defaultValue;
            case Number n -> n.intValue();
            case String s -> {
                try {
                    yield Integer.parseInt(s.trim());
                } catch (NumberFormatException ignored) {
                    yield defaultValue;
                }
            }
            default -> defaultValue;
        };
    }

    static boolean getBoolean(Map<String, Object> map, String key, boolean defaultValue) {
        return switch (map.get(key)) {
            case null -> defaultValue;
            case Boolean b -> b;
            case String s -> ConfigLoader.parseBool(s, defaultValue);
            default -> defaultValue;
        };
    }

    static String getString(Map<String, Object> map, String key, String defaultValue) {
        Object val = map.get(key);
        return val != null ? val.toString() : defaultValue;
    }

    /**
     * 解析 8583 自定义域表（M06）：{@code config.fields}——域号 -> {type, fixedLen, varLen}。
     *
     * <p>判据（fail-fast，建 codec 时抛 {@link IllegalArgumentException}，**不静默回落默认表**——
     * 否则报文按错误域表解析、错位比拒绝启动糟得多）：
     * <ul>
     *   <li>整个 fields 缺失/为 null ⇒ null（用内置银联默认表，向后兼容）</li>
     *   <li>fields 非 Map、域号非 2~128、type 非 n/b/a、varLen 非 0/2/3、
     *       定长（varLen=0）缺 fixedLen 或 ≤0 ⇒ 抛错</li>
     * </ul>
     */
    @SuppressWarnings("unchecked")
    static Map<Integer, Iso8583Codec.FieldSpec> parseIso8583Fields(Object raw) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Map<?, ?> rawMap)) {
            throw new IllegalArgumentException("iso8583 codec 的 fields 配置非法（应为映射）: " + raw);
        }
        Map<Integer, Iso8583Codec.FieldSpec> out = new java.util.LinkedHashMap<>();
        for (Map.Entry<?, ?> e : rawMap.entrySet()) {
            int field;
            try {
                field = Integer.parseInt(e.getKey().toString().trim());
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("iso8583 fields 域号须为数字: " + e.getKey());
            }
            if (field < 2 || field > 128) {
                throw new IllegalArgumentException("iso8583 fields 域号须在 2~128: " + field);
            }
            if (!(e.getValue() instanceof Map<?, ?> sm)) {
                throw new IllegalArgumentException("iso8583 fields[" + field + "] 非法（应为映射）: " + e.getValue());
            }
            Map<String, Object> spec = (Map<String, Object>) sm;
            String type = spec.get("type") == null ? "n" : spec.get("type").toString().trim();
            int typeCode = switch (type) {
                case "n" -> 0;
                case "b" -> 1;
                case "a" -> 2;
                default -> -1;
            };
            if (typeCode < 0) {
                throw new IllegalArgumentException("iso8583 fields[" + field + "].type 非法（应为 n/b/a）: " + type);
            }
            int varLen = getInt(spec, "varLen", 0);
            if (varLen != 0 && varLen != 2 && varLen != 3) {
                throw new IllegalArgumentException("iso8583 fields[" + field + "].varLen 非法（应为 0/2/3）: " + varLen);
            }
            int fixedLen = getInt(spec, "fixedLen", varLen > 0 ? -1 : 0);
            if (varLen == 0 && fixedLen <= 0) {
                throw new IllegalArgumentException("iso8583 fields[" + field + "] 定长域须给正的 fixedLen");
            }
            out.put(field, new Iso8583Codec.FieldSpec(typeCode, fixedLen, varLen));
        }
        if (out.isEmpty()) {
            return null;   // 空表视同未配置（用默认表）——比「一个域都解析不了」的哑表安全
        }
        return out;
    }
}
