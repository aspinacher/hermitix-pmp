package com.bb_docs.hermitix.orbit.openintegration;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 事件目录（{@link EventSchemaList}）：只读投影 + {@code sys_config} 覆盖。
 *
 * <p>钉的是两件事：① <b>目录是只读投影</b>——不建表、不写入，接口只把「平台当前可订阅的事件类型」列出来；
 * ② <b>可被配置覆盖</b>——新插件发布新事件后不必等本模块发版。</p>
 *
 * @author aspinacher
 * @since 2026-11-28
 */
class EventSchemaTests extends OpenTestBase {

    /** 内置清单：列出平台当前在发的事件类型（code + label）。 */
    @Test
    void listsBuiltinEventCatalog() {
        List<Map<String, Object>> catalog = items(new EventSchemaList().handle(context("GET", null)));

        assertFalse(catalog.isEmpty(), "目录不该是空的");
        assertTrue(catalog.stream().anyMatch(e -> "defect.changed".equals(e.get("code"))),
                "含缺陷变更事件");
        assertTrue(catalog.stream().allMatch(e -> e.get("label") != null), "每项都带中文名");
    }

    /** sys_config 覆盖优先于内置清单（运维加新事件不必等发版）。 */
    @Test
    void sysConfigOverridesBuiltinCatalog() {
        db.execute("insert into sys_config (config_key, config_value) values (?, ?)",
                List.of(OpenEvents.CONFIG_KEY,
                        "[{\"code\":\"my.custom.event\",\"label\":\"自定义事件\"}]"));

        List<Map<String, Object>> catalog = items(new EventSchemaList().handle(context("GET", null)));

        assertEquals(1, catalog.size(), "覆盖后以配置为准");
        assertEquals("my.custom.event", catalog.get(0).get("code"));
        assertEquals("自定义事件", catalog.get(0).get("label"));
    }

    /** 配置坏了 ⇒ 回落内置清单（一个坏配置不该让整个目录接口挂掉）。 */
    @Test
    void brokenConfigFallsBackToBuiltinCatalog() {
        db.execute("insert into sys_config (config_key, config_value) values (?, ?)",
                List.of(OpenEvents.CONFIG_KEY, "not-json"));

        List<Map<String, Object>> catalog = items(new EventSchemaList().handle(context("GET", null)));

        assertFalse(catalog.isEmpty(), "坏配置回落内置清单");
        assertTrue(catalog.stream().anyMatch(e -> "defect.changed".equals(e.get("code"))));
    }
}
