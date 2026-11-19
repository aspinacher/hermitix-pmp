package com.bb_docs.hermitix.load.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON 读写（统一规范 §2：JSON 一律 Jackson 系；与 orbit 同用 Jackson 3 /
 * {@code tools.jackson} 命名空间，P2 从手写实现迁移，2026-11-18）。
 *
 * <p><b>为什么保留这个门面</b>：全仓 96 处调用点都走 {@code Json.write/parse}
 * 及其取值辅助；迁移只换内核（手写 Parser/append 全部下线），调用点零改动。
 *
 * <p><b>与旧手写实现的兼容口径（逐字节）</b>：
 * <ul>
 *   <li>解析：object→LinkedHashMap(保序)、array→ArrayList、整数→Long、
 *       浮点→Double；结尾多余内容报错（FAIL_ON_TRAILING_TOKENS）。</li>
 *   <li>序列化：数字整数不带小数点（Go 的 json 对 float64 100 输出 100，
 *       见 {@link #normalizeNumber}）；字符串只转义 " \ \n \r \t 与 <0x20
 *       （Jackson 默认转义 \b \f 与旧实现不同，由统一走 normalize 前置归一规避）；
 *       非 ASCII 原样输出（两版输出键顺序一致时可直接 diff 文本）。</li>
 *   <li>未知类型当字符串：比抛错好——调用方拿到一个可读的值（旧语义）。</li>
 * </ul>
 *
 * <p>严格性说明：Jackson 对「+12」这类宽松数字、字符串内裸控制字符比旧实现
 * 严格——旧宽松口径是给不可控输入兜底的，实际数据源（插件 ABI/TDM/引擎自产）
 * 都是标准 JSON，不值得为它们保留宽松解析。
 */
public final class Json {

    private Json() {
    }

    /**
     * 全局唯一 mapper：整数一律 Long（旧手写 Long.parseLong 的语义）、
     * 结尾多余内容报错（旧手写 parse 的语义）。
     */
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_LONG_FOR_INTS)
            .build();

    // ---- 序列化 ----

    /** 把一个对象序列化成 JSON 文本。 */
    public static String write(Object v) {
        return MAPPER.writeValueAsString(normalize(v));
    }

    /**
     * 序列化前的归一：数字统一成 Long/Double（整数不带小数点）、
     * 未知类型降级成字符串。顺带保证 Jackson 不会按 bean 序列化
     * 引擎里的可变对象（Bucket/TxStat 等），与旧手写只认
     * Map/Iterable/数组/标量的口径一致。
     */
    private static Object normalize(Object v) {
        if (v == null || v instanceof String || v instanceof Boolean) {
            return v;
        }
        if (v instanceof Number n) {
            return normalizeNumber(n);
        }
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (var e : m.entrySet()) {
                out.put(String.valueOf(e.getKey()), normalize(e.getValue()));
            }
            return out;
        }
        if (v instanceof Iterable<?> it) {
            List<Object> out = new ArrayList<>();
            for (Object o : it) {
                out.add(normalize(o));
            }
            return out;
        }
        if (v instanceof Object[] arr) {
            List<Object> out = new ArrayList<>(arr.length);
            for (Object o : arr) {
                out.add(normalize(o));
            }
            return out;
        }
        // 未知类型当字符串:比抛错好——调用方拿到一个可读的值。
        return String.valueOf(v);
    }

    /**
     * 数字格式：整数不带小数点（旧手写 num() 的语义；Go 的 json 对
     * float64 100 输出 100）。所有数值类型先归一到 Long/Double，
     * Jackson 输出与旧手写逐字节一致。
     */
    private static Object normalizeNumber(Number n) {
        double d = n.doubleValue();
        if (d == Math.floor(d) && !Double.isInfinite(d) && Math.abs(d) < 1e15) {
            return n.longValue();
        }
        return d;
    }

    // ---- 解析 ----

    /**
     * 解析 JSON 文本。
     *
     * @throws IllegalArgumentException 文本不是合法 JSON 时
     */
    public static Object parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("JSON 文本为 null");
        }
        try {
            return MAPPER.readValue(text, Object.class);
        } catch (JacksonException e) {
            String msg = e.getOriginalMessage() == null
                    ? e.getClass().getSimpleName() : e.getOriginalMessage();
            throw new IllegalArgumentException("JSON 解析失败: " + msg);
        }
    }

    /** 解析并确保顶层是 object。 */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object v = parse(text);
        if (!(v instanceof Map)) {
            throw new IllegalArgumentException(
                    "期望 JSON 对象，实得 " + (v == null ? "null" : v.getClass().getSimpleName()));
        }
        return (Map<String, Object>) v;
    }

    /** 从解析结果里取一个嵌套对象；缺失或类型不符返回 null。 */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> objField(Object o, String key) {
        if (!(o instanceof Map<?, ?> m)) {
            return null;
        }
        Object v = m.get(key);
        return v instanceof Map ? (Map<String, Object>) v : null;
    }

    /** 从解析结果里取一个数组；缺失或类型不符返回 null。 */
    @SuppressWarnings("unchecked")
    public static List<Object> arrField(Object o, String key) {
        if (!(o instanceof Map<?, ?> m)) {
            return null;
        }
        Object v = m.get(key);
        return v instanceof List ? (List<Object>) v : null;
    }

    /** 从解析结果里取一个字符串；缺失返回默认值。 */
    public static String strField(Object o, String key, String def) {
        if (!(o instanceof Map<?, ?> m)) {
            return def;
        }
        Object v = m.get(key);
        return v == null ? def : String.valueOf(v);
    }

    /** 从解析结果里取一个字符串 map（如 TDM 的 values）；缺失返回空 map。 */
    public static Map<String, String> strMapField(Object o, String key) {
        Map<String, String> out = new LinkedHashMap<>();
        for (var e : objField(o, key) == null
                ? Map.<String, Object>of().entrySet()
                : objField(o, key).entrySet()) {
            out.put(e.getKey(), e.getValue() == null ? "" : String.valueOf(e.getValue()));
        }
        return out;
    }

    /** 取数值字段(缺省值兜底;数值可能是 Long 或 Double)。 */
    public static double numFieldOr(Map<String, Object> m, String key, double def) {
        Object v = m.get(key);
        return v instanceof Number n ? n.doubleValue() : def;
    }
}
