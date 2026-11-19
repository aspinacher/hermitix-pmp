package com.bb_docs.hermitix.orbit.web;

import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * **配置 schema 目录**（S-43）：类路径 {@code config/config-schema.json} 的加载与按 section 过滤。
 *
 * <p>schema 是<b>数据而非代码</b>：键 → kind/scope 元数据由 resources/config/config-schema.json 提供
 * （与前端 configSections.ts 同源生成），前端据此渲染控件，杜绝文本框乱填。</p>
 */
public final class ConfigSchemaCatalog {

    private static volatile List<Map<String, Object>> cache;

    private ConfigSchemaCatalog() {
    }

    /** 全部 section（含 fields）。懒加载缓存（不可变数据）。 */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> sections() {
        if (cache == null) {
            try (InputStream in = ConfigSchemaCatalog.class.getClassLoader().getResourceAsStream("config/config-schema.json")) {
                if (in == null) {
                    throw new IllegalStateException("类路径缺 config/config-schema.json（S-43 schema 资源）");
                }
                String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                Map<String, Object> root = new ObjectMapper().readValue(json, Map.class);
                cache = (List<Map<String, Object>>) root.get("sections");
            } catch (Exception e) {
                throw new IllegalStateException("读 config-schema.json 失败：" + e.getMessage(), e);
            }
        }
        return cache;
    }

    /** 某 section 的字段元数据列表（schema 里找不到给空表）。 */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> fieldsOf(String section) {
        for (Map<String, Object> sec : sections()) {
            if (section.equals(String.valueOf(sec.get("key")))) {
                Object fields = sec.get("fields");
                return fields instanceof List ? (List<Map<String, Object>>) fields : List.of();
            }
        }
        return List.of();
    }
}
