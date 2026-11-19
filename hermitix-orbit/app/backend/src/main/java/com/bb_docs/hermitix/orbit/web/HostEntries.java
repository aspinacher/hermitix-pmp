package com.bb_docs.hermitix.orbit.web;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

/**
 * **宿主内置入口**（资源文件 {@code db/layout/host-entries.json}）。
 *
 * <p>布局方案能编排的入口有三类来源：插件菜单（清单）、插件前端页（清单）、
 * 以及**宿主自己提供的**那些——首页 / 项目设置 / 项目管理 / 设置各页 / 8 个工作类型。
 * 后者不在任何插件清单里，但它们**真实存在**，故也要能编进布局。</p>
 *
 * <p><b>为什么是资源文件而不是代码常量</b>：遵「不硬编码」铁律——这些入口会随产品演进
 * （新增设置页、改类型路由），写死在 Java 里就成了第二份真源，与前端各写一份必然分叉。
 * 放资源文件则：改一处即生效，且能被 compliance 自检（校验每个 path 真实存在）。</p>
 *
 * <p><b>工作类型节点</b>（{@code type:xxx}）也在此声明：它们不是菜单，而是「切工作空间第三维」
 * 的入口——出厂默认方案 4 的左栏类型树就靠它们（点类型 → 切类型 → 进该类型的首个页面）。</p>
 *
 * @author aspinacher
 * @since 2026-10-24
 */
final class HostEntries {

    private static final Logger log = LoggerFactory.getLogger(HostEntries.class);

    /** 资源文件路径（classpath 相对）。 */
    private static final String RESOURCE = "db/layout/host-entries.json";

    /** JSON 序列化（项目统一用 Jackson 3）。 */
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 解析结果：入口列表。 */
    static final class Loaded {
        private final List<Map<String, Object>> entries;

        Loaded(List<Map<String, Object>> entries) {
            this.entries = entries;
        }

        /** 全部宿主入口（形状与 catalog 项一致）。 */
        List<Map<String, Object>> entries() {
            return entries;
        }
    }

    private HostEntries() {
    }

    /**
     * 读宿主入口清单。
     *
     * <p>读不到时返回**空列表**（不是崩）：布局机制降级为「只有插件入口可编排」，
     * 外壳仍有出厂默认方案兜底，不至于开不了机。</p>
     */
    static Loaded load() {
        try (InputStream stream = HostEntries.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                log.warn("缺少宿主入口资源：{}", RESOURCE);
                return new Loaded(List.of());
            }
            String body = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            Map<String, Object> parsed = JSON.readValue(body, Map.class);
            Object raw = parsed.get("entries");
            List<Map<String, Object>> entries = new ArrayList<>();
            if (raw instanceof List) {
                for (Object entry : (List<?>) raw) {
                    if (entry instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> item = new LinkedHashMap<>((Map<String, Object>) entry);
                        // 统一形状：catalog 项的字段名一致
                        item.putIfAbsent("builtin", true);
                        item.putIfAbsent("order", 900);
                        entries.add(item);
                    }
                }
            }
            return new Loaded(entries);
        } catch (IOException | RuntimeException ex) {
            log.warn("读取宿主入口资源失败：{}", ex.getMessage());
            return new Loaded(List.of());
        }
    }
}
