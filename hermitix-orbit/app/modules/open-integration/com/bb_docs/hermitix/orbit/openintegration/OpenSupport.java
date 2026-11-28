package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * M05 开放集成域的公共小工具：路径 id 解析、secret 的生成与哈希、敏感值遮罩、事件类型集合规范化。
 *
 * <p><b>为什么路径 id 不能用 {@code ctx.pathId("id")}</b>：那个助手只认数字（正则 {@code -?\d+}），
 * 而本模块的主键是 ULID（26 位字符串，规约 §3.1）——用它会把每一个合法 id 都判成非法。
 * 故本类提供 {@link #pathId}：取值 + 校验 ULID 形态，非法返回 {@code null} 由处理器回 1001。</p>
 *
 * <p><b>为什么 secret 存 SHA-256 而不是 bcrypt</b>：平台口令哈希走 bcrypt（{@code ctx.hashPassword}），
 * 那是给<b>人选的低熵口令</b>用的——慢哈希是为了拖慢字典攻击。而 API 密钥是 256 位随机数，
 * 没有字典可攻；这里要的是「能按哈希反查那一行」（拿密钥来校验时定位记录），慢哈希反而不可用
 * （bcrypt 每次结果不同，无法用哈希做等值查询）。故用 SHA-256，十六进制 64 位正合 {@code char(64)} 列宽。</p>
 *
 * @author aspinacher
 * @since 2026-11-28
 */
final class OpenSupport {

    /** 事件类型码的形态：{@code <模块>.<对象>.<动作>}（小写点分），与平台事件命名一致。 */
    private static final String EVENT_CODE = "[a-z0-9]+(\\.[a-z0-9]+)+";

    /** 敏感键名里出现这些片段即视为密钥类字段（回显时遮罩）。 */
    private static final List<String> SENSITIVE = List.of("secret", "token", "password", "passwd", "apikey", "api_key");

    private static final SecureRandom RANDOM = new SecureRandom();

    private static final ObjectMapper JSON = new ObjectMapper();

    private OpenSupport() {
    }

    /**
     * 取路径里的 ULID 主键。
     *
     * @param ctx 请求上下文
     * @return 合法 ULID 返回其值；缺失或形态不对返回 {@code null}（由处理器回 1001）
     */
    static String pathId(ScriptContext ctx) {
        String raw = ctx.request.pathVar("id");
        if (raw == null) {
            return null;
        }
        String id = raw.trim().toUpperCase(Locale.ROOT);
        return isUlid(id) ? id : null;
    }

    /** ULID 形态：26 位 Crockford Base32（大写；字母表无 I / L / O / U）。 */
    static boolean isUlid(String value) {
        if (value == null || value.length() != 26) {
            return false;
        }
        for (int i = 0; i < 26; i++) {
            if ("0123456789ABCDEFGHJKMNPQRSTVWXYZ".indexOf(value.charAt(i)) < 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * 生成一个新的对外 secret（256 位随机，Base64URL 无填充）。
     *
     * @param kind 用途前缀（{@code hbx} / {@code hbs}），便于人在日志与工单里一眼认出是哪类密钥
     * @return 明文 secret——<b>只在签发响应里出现这一次</b>，落库的是它的哈希
     */
    static String newSecret(String kind) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return kind + "_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** secret 的 SHA-256 十六进制（64 位小写）——落库的就是它。 */
    static String hashSecret(String secret) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                out.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException ex) {
            // JDK 必备 SHA-256，走到这里说明运行环境异常，不该吞掉
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    /**
     * secret 的可展示前缀：供列表页让人认出「是哪一把密钥」，又不至于暴露密钥本体。
     *
     * @param secret 明文 secret
     * @return 前缀（含用途前缀与若干随机字符）
     */
    static String secretPrefix(String secret) {
        if (secret == null || secret.isEmpty()) {
            return "";
        }
        int underscore = secret.indexOf('_');
        int cut = underscore < 0 ? 8 : Math.min(secret.length(), underscore + 5);
        return secret.substring(0, cut);
    }

    /** 遮罩后的 secret 展示形态：前缀 + 固定掩码（原长不外泄）。 */
    static String maskedSecret(String prefix) {
        return (prefix == null ? "" : prefix) + "******";
    }

    /**
     * 事件类型集合规范化：去空白、去重、字典序排序、逗号连接。
     *
     * <p><b>为什么必须规范化</b>：唯一键是「（事件类型集合, URL）」——同一批事件写成
     * {@code "b,a"} 与 {@code "a,b"} 必须是同一件事，故入库前统一形态，否则唯一键形同虚设。</p>
     *
     * @param raw 请求体里的事件类型数组
     * @return 规范化后的逗号串；入参不是数组时返回 {@code null}（由处理器判非法）
     */
    static String normalizeEventTypes(Object raw) {
        List<String> codes = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item == null) {
                    continue;
                }
                String code = item.toString().trim().toLowerCase(Locale.ROOT);
                if (!code.isEmpty() && !codes.contains(code)) {
                    codes.add(code);
                }
            }
        }
        codes.sort(String::compareTo);
        return String.join(",", codes);
    }

    /** 事件类型码是否形态合法（{@code <模块>.<对象>.<动作>}）。 */
    static boolean validEventCode(String code) {
        return code != null && code.matches(EVENT_CODE);
    }

    /** 拆开规范化后的事件类型集合。 */
    static List<String> splitEventTypes(String normalized) {
        List<String> codes = new ArrayList<>();
        if (normalized == null || normalized.isEmpty()) {
            return codes;
        }
        for (String code : normalized.split(",")) {
            String trimmed = code.trim();
            if (!trimmed.isEmpty()) {
                codes.add(trimmed);
            }
        }
        return codes;
    }

    /**
     * 事件类型集合的指纹：唯一键用它代替变长文本列。
     *
     * <p><b>为什么不用 {@code (event_types, url)} 直接做唯一键</b>：{@code event_types} 与 {@code url}
     * 都是 utf8mb4 的变长列，复合唯一键会顶破 InnoDB 3072 字节的索引长度上限；
     * 用定长 64 位摘要参与唯一键，语义不变（同一组事件 + 同一 URL 不可重复订阅）。</p>
     */
    static String eventKey(String normalizedEventTypes) {
        return hashSecret(normalizedEventTypes);
    }

    /** 对象 → JSON 字符串（配置列落库用）。 */
    static String toJson(Object value) {
        return JSON.writeValueAsString(value);
    }

    /**
     * JSON 字符串 → 对象（配置列回读用）。
     *
     * @param raw 库里的 JSON 文本
     * @return 解析出的对象；空串或非法 JSON 返回空 Map（不让脏数据把整个列表接口打挂）
     */
    static Map<String, Object> fromJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Object parsed = JSON.readValue(raw, Object.class);
            if (parsed instanceof Map<?, ?> map) {
                Map<String, Object> out = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    out.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                return out;
            }
            return new LinkedHashMap<>();
        } catch (Exception ignored) {
            // 脏数据不该让整个接口 500：退化成空配置
            return new LinkedHashMap<>();
        }
    }

    /**
     * 递归遮罩配置里的敏感键（键名含 secret / token / password 等）。
     *
     * <p>与 notification 模块的 {@code maskConfig} 同口径：敏感键以 {@code ******} 回显，
     * 让前端能看出「这里配了密钥」而拿不到密钥本体。</p>
     */
    static Object maskConfig(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return value;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey());
            boolean sensitive = SENSITIVE.stream().anyMatch(key.toLowerCase(Locale.ROOT)::contains);
            out.put(key, sensitive ? "******" : maskConfig(entry.getValue()));
        }
        return out;
    }

    /**
     * 同名密钥数——名称全局唯一，签发与轮换都要先查重。
     *
     * <p>除唯一键外再加一层应用层查重，是为了把「重名」变成一句可读的 1005，
     * 而不是让唯一键冲突冒成 500。</p>
     */
    static long countApiKeyName(ScriptContext ctx, String name) {
        Map<String, Object> row = ctx.db.one(ctx.sql("open.apiKey.countName"), java.util.List.of(name));
        return row == null || row.get("c") == null ? 0L : ((Number) row.get("c")).longValue();
    }

    /**
     * 同类型连接器数——唯一键是「类型」一列（契约 uk_类型），创建时先查重。
     *
     * <p>除唯一键外再加一层应用层查重，是为了把「同类型重复」变成一句可读的 1005，
     * 而不是让唯一键冲突冒成 500。</p>
     */
    static long countConnectorType(ScriptContext ctx, String type) {
        Map<String, Object> row = ctx.db.one(ctx.sql("open.connector.countType"), java.util.List.of(type));
        return row == null || row.get("c") == null ? 0L : ((Number) row.get("c")).longValue();
    }

    /** 取非空文本；空 / 纯空白 → {@code null}。 */
    static String trimmedOrNull(Object value) {
        if (value == null) {
            return null;
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    /** 库里的 0/1、true/false 统一成布尔（与既有模块同口径）。 */
    static boolean truthy(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        return value instanceof Number n && n.intValue() != 0;
    }
}
