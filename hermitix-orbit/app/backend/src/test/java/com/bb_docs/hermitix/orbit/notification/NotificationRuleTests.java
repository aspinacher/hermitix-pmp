package com.bb_docs.hermitix.orbit.notification;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通知的**事件类别规则**（S-78）：目录一处定义与外置覆盖、类别码由发布事件归出、
 * 建 / 改渠道时订阅的整表替换。
 *
 * <p>投递侧（按类别挑渠道、站内 / 外发出口）见 {@link NotificationDeliveryTests}。</p>
 *
 * @author aspinacher
 * @since 2026-10-31
 */
class NotificationRuleTests extends NotificationTestBase {

    // ---------- 目录：一处定义 + 外置覆盖 ----------

    @Test
    void catalogFallsBackToBuiltIn() {
        List<Map<String, String>> catalog = NotifyEvents.catalog(ctx(null, null, null));
        assertEquals(NotifyEvents.DEFAULTS, catalog);
        assertTrue(NotifyEvents.codes(ctx(null, null, null)).contains("defect.created"));
        assertTrue(NotifyEvents.codes(ctx(null, null, null)).contains("defect.assigned"),
                "缺陷指派（S-206）也在目录里，站内偏好才有得选");
        assertTrue(NotifyEvents.codes(ctx(null, null, null)).contains("execution.finished"),
                "压测完成（S-206 第二批）同理");
        assertTrue(NotifyEvents.codes(ctx(null, null, null)).contains("board.mentioned"),
                "待办 @提及（S-206 第三批）同理");
    }

    @Test
    void catalogIsOverriddenByConfig() {
        db.execute("insert into sys_config (config_key, config_value) values (?, ?)",
                Arrays.asList(NotifyEvents.CONFIG_KEY,
                        "[{\"code\":\"custom.event\",\"label\":\"自定义\"},{\"code\":\"noLabel\"}]"));
        List<Map<String, String>> catalog = NotifyEvents.catalog(ctx(null, null, null));
        assertEquals(2, catalog.size());
        assertEquals("custom.event", catalog.get(0).get("code"));
        assertEquals("自定义", catalog.get(0).get("label"));
        assertEquals("noLabel", catalog.get(1).get("label"), "缺 label 回填 code");
    }

    @Test
    void catalogFallsBackWhenConfigIsGarbage() {
        db.execute("insert into sys_config (config_key, config_value) values (?, ?)",
                Arrays.asList(NotifyEvents.CONFIG_KEY, "not json"));
        assertEquals(NotifyEvents.DEFAULTS, NotifyEvents.catalog(ctx(null, null, null)));
    }

    // ---------- 类别码：由发布事件归出 ----------

    @Test
    void categoryOfMapsDefectEvents() {
        assertEquals("defect.transitioned",
                NotifyEvents.categoryOf("defect.changed", defectPayload("TRANSITIONED", 7L)));
        assertEquals("defect.created",
                NotifyEvents.categoryOf("defect.changed", defectPayload("CREATED", 7L)));
        assertEquals("defect.assigned",
                NotifyEvents.categoryOf("defect.changed", defectPayload("ASSIGNED", 7L)));
        assertEquals("defect.created", NotifyEvents.categoryOf("defect.changed", Map.of()),
                "缺 eventType 按新建（与成文口径一致）");
        assertEquals("other.event", NotifyEvents.categoryOf("other.event", Map.of()), "未知事件回落事件名");
        assertNull(NotifyEvents.categoryOf(null, Map.of()));
    }

    @Test
    void categoryOfMapsOnlyFinishedExecutions() {
        assertEquals("execution.finished",
                NotifyEvents.categoryOf("perf.execution.changed", executionPayload("DONE", "alice")));
        assertEquals("execution.finished",
                NotifyEvents.categoryOf("perf.execution.changed", executionPayload("FAILED", "alice")));
        assertNull(NotifyEvents.categoryOf("perf.execution.changed", executionPayload("RUNNING", "alice")),
                "领取 / 进度 / 停止都不算「完成」，不归类别");
        assertNull(NotifyEvents.categoryOf("perf.execution.changed", executionPayload("STOPPED", "alice")));
    }

    @Test
    void categoryOfMapsBoardMentions() {
        assertEquals("board.mentioned", NotifyEvents.categoryOf("board.mention", Map.of()),
                "评论里 @ 到人是一个类别");
    }

    // ---------- 纯函数：ruleMatches ----------

    @Test
    void ruleMatchesSemantics() {
        assertTrue(ChannelSupport.ruleMatches(Set.of(), "defect.created"), "零订阅收全部");
        assertTrue(ChannelSupport.ruleMatches(null, "defect.created"), "未设规则收全部");
        assertTrue(ChannelSupport.ruleMatches(Set.of("defect.created"), "defect.created"));
        assertFalse(ChannelSupport.ruleMatches(Set.of("defect.created"), "defect.transitioned"));
        assertFalse(ChannelSupport.ruleMatches(Set.of("defect.created"), null));
    }

    // ---------- 建 / 改渠道：订阅整表替换 ----------

    @Test
    void createStoresSubscriptions() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "只收流转");
        body.put("events", List.of("defect.transitioned", "defect.transitioned", ""));
        Object created = new ChannelCreate().handle(ctx(null, body, null));
        long id = ((Number) ((Map<?, ?>) ((Map<?, ?>) created).get("data")).get("id")).longValue();
        assertEquals(List.of("defect.transitioned"), ChannelSupport.rulesOf(new com.bb_docs.hermitix.orbit.script.ScriptContext(db), id),
                "去重去空，只留所选");
    }

    @Test
    void createRejectsUnknownEventCode() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "乱订");
        body.put("events", List.of("nope.event"));
        assertEquals(1001, code(new ChannelCreate().handle(ctx(null, body, null))),
                "目录外类别应被拒");
    }

    @Test
    void createRejectsNonArrayEvents() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "怪订阅");
        body.put("events", "defect.created");
        assertEquals(1001, code(new ChannelCreate().handle(ctx(null, body, null))));
    }

    @Test
    void updateReplacesSubscriptions() {
        long id = seedChannel("渠道");
        seedRule(id, "defect.created");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("events", List.of("defect.transitioned"));
        new ChannelUpdate().handle(ctx(null, body, null, id));
        assertEquals(List.of("defect.transitioned"),
                ChannelSupport.rulesOf(new com.bb_docs.hermitix.orbit.script.ScriptContext(db), id),
                "整表替换：旧订阅被清");
    }

    @Test
    void updateWithoutEventsFieldKeepsSubscriptions() {
        long id = seedChannel("渠道");
        seedRule(id, "defect.created");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "改个名");
        new ChannelUpdate().handle(ctx(null, body, null, id));
        assertEquals(List.of("defect.created"),
                ChannelSupport.rulesOf(new com.bb_docs.hermitix.orbit.script.ScriptContext(db), id),
                "字段未出现＝不修改订阅");
    }

    @Test
    void deleteChannelClearsSubscriptions() {
        long id = seedChannel("渠道");
        seedRule(id, "defect.created");
        new ChannelDelete().handle(ctx(null, null, null, id));
        assertEquals(0, db.count("select count(*) from notification_rule where channel_id = ?", List.of(id)));
    }
}
