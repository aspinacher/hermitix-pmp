package com.bb_docs.hermitix.orbit.executor;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Machine 资源（ops_resource）的**字段拆装**小工具（S-309 R2）：执行机的地址/并发存 `spec`，
 * 相位/占用/存活存 `status`——两列都是 JSON，拆装在本插件内用 Jackson 完成，SQL 只做整列读写
 * （H2 测试轨与 MySQL 双方言等价，不依赖任何方言 JSON 函数）。
 *
 * <p>H2 实证：json 列经 JDBC 读回是 `byte[]`（MySQL 是字符串）——parse 对两者都认，
 * 读侧永不因观测列的脏数据而炸。</p>
 */
final class MachineSupport {

    private static final ObjectMapper JSON = new ObjectMapper();

    private MachineSupport() {
    }

    /** 读一台 Machine（含原文 spec/status）；不存在返回 null。 */
    static Map<String, Object> machine(ScriptContext ctx, long nodeId) {
        return ctx.db.one(ctx.sql("executor.node.byId"), List.of(nodeId));
    }

    /** 按名读（NodeCreate 幂等 / NodeRegister 认领）。 */
    static Map<String, Object> byName(ScriptContext ctx, String name) {
        return ctx.db.one(ctx.sql("executor.node.byName"), List.of(name));
    }

    /** JSON 文本/二进制/Map → 可变 Map（损坏按空对象兜底——观测列允许脏，读侧不炸）。 */
    @SuppressWarnings("unchecked")
    static LinkedHashMap<String, Object> parse(Object json) {
        if (json instanceof Map<?, ?> map) {
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
        if (json instanceof byte[] bytes) {
            return parse(new String(bytes, StandardCharsets.UTF_8));
        }
        if (json == null) {
            return new LinkedHashMap<>();
        }
        try {
            return new LinkedHashMap<>(JSON.readValue(json.toString(), Map.class));
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    /** Map → JSON 文本（失败按空对象兜底）。 */
    static String toJson(Map<String, Object> value) {
        try {
            return JSON.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception e) {
            return "{}";
        }
    }
}
