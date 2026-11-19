package com.bb_docs.hermitix.orbit.notification;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通知的**投递侧**（S-78 / S-206）：按事件类别挑渠道 + 站内出口 + 外发出口。
 *
 * <p>钉住三件事：① **零订阅＝收全部**（旧渠道行为不变）；② **站内出口只投给该投的人**
 * ——被指派人 / 执行人 / 被 @ 的人，且作者自己不进箱、收件人关掉该类别就不投；
 * ③ **外发与收件人无关**——渠道订阅的是**事件类别**，认不出执行人也照发。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
class NotificationDeliveryTests extends NotificationTestBase {

    // ---------- 投递：按事件类别挑渠道 ----------

    @Test
    void deliveryFiltersChannelsByEventCategory() {
        long allEvents = seedChannel("全收");
        long onlyCreated = seedChannel("只收新建");
        seedRule(onlyCreated, "defect.created");

        // 流转事件：全收渠道收到，只订「新建」的渠道收不到
        new DefectNotifyHandler().handle(ctx("defect.changed", null, defectPayload("TRANSITIONED", 7L)));
        assertEquals(1, recordsOf(allEvents), "零订阅＝全收");
        assertEquals(0, recordsOf(onlyCreated), "未订流转，不该收到");

        // 新建事件：两者都收到
        new DefectNotifyHandler().handle(ctx("defect.changed", null, defectPayload("CREATED", 7L)));
        assertEquals(2, recordsOf(allEvents));
        assertEquals(1, recordsOf(onlyCreated));
    }

    // ---------- 站内出口：缺陷指派 → 被指派人（S-206）----------

    @Test
    void assignedEventLandsInAssigneeInbox() {
        new DefectNotifyHandler().handle(ctx("defect.changed", null, assignedPayload(42, 9)));
        assertEquals(1, inAppOf(42), "被指派人收到站内消息");
        assertEquals("defect.assigned", db.one(
                "select category from me_message where recipient_id = ?", List.of(42)).get("category"));
        assertEquals(0, inAppOf(9), "指派的人自己不进箱");
    }

    @Test
    void assignedEventSkipsSelfAssignment() {
        new DefectNotifyHandler().handle(ctx("defect.changed", null, assignedPayload(42, 42)));
        assertEquals(0, inAppOf(42), "自己指派给自己不发");
    }

    @Test
    void assignedEventWithoutRecipientWritesNothing() {
        java.util.Map<String, Object> payload = defectPayload("ASSIGNED", 7L);
        payload.put("actorId", 9);
        new DefectNotifyHandler().handle(ctx("defect.changed", null, payload));
        assertEquals(0, db.count("select count(*) from me_message", List.of()), "无被指派人＝不发站内");
    }

    @Test
    void assignedEventRespectsInAppPreference() {
        db.insert("insert into me_message_pref (user_id, category, inapp, email) values (?, ?, 0, 0)",
                Arrays.asList(42L, "defect.assigned"));
        new DefectNotifyHandler().handle(ctx("defect.changed", null, assignedPayload(42, 9)));
        assertEquals(0, inAppOf(42), "收件人关掉了该类别的站内消息");
    }

    @Test
    void onlyAssignedCategoryGoesInApp() {
        // 新建 / 流转没有明确收件人，不该往站内投
        new DefectNotifyHandler().handle(ctx("defect.changed", null, defectPayload("CREATED", 7L)));
        new DefectNotifyHandler().handle(ctx("defect.changed", null, defectPayload("TRANSITIONED", 7L)));
        assertEquals(0, db.count("select count(*) from me_message", List.of()));
    }

    // ---------- 站内出口：压测完成 → 执行人（S-206 第二批）----------

    @Test
    void finishedExecutionLandsInOperatorInbox() {
        long uid = seedUser("alice");
        new ExecutionNotifyHandler().handle(ctx("perf.execution.changed", null, executionPayload("DONE", "alice")));
        assertEquals(1, inAppOf(uid), "执行人收到「压测完成」");
        assertEquals("execution.finished", db.one(
                "select category from me_message where recipient_id = ?", List.of(uid)).get("category"));
    }

    @Test
    void nonFinishedStatusDoesNotNotify() {
        long uid = seedUser("alice");
        for (String status : List.of("PENDING", "RUNNING", "STOPPED")) {
            new ExecutionNotifyHandler().handle(
                    ctx("perf.execution.changed", null, executionPayload(status, "alice")));
        }
        assertEquals(0, inAppOf(uid), "只有「完成」才发站内");
    }

    @Test
    void finishedExecutionWithUnknownOperatorIsDropped() {
        new ExecutionNotifyHandler().handle(ctx("perf.execution.changed", null, executionPayload("DONE", "nobody")));
        assertEquals(0, db.count("select count(*) from me_message", List.of()), "用户名对不上用户表＝不发");
    }

    @Test
    void finishedExecutionRespectsInAppPreference() {
        long uid = seedUser("alice");
        db.insert("insert into me_message_pref (user_id, category, inapp, email) values (?, ?, 0, 0)",
                Arrays.asList(uid, "execution.finished"));
        new ExecutionNotifyHandler().handle(ctx("perf.execution.changed", null, executionPayload("DONE", "alice")));
        assertEquals(0, inAppOf(uid), "执行人关掉了该类别的站内消息");
    }

    // ---------- 站内出口：待办 @提及 → 被 @ 的人（S-206 第三批）----------

    @Test
    void mentionLandsInEveryMentionedInbox() {
        long bob = seedUser("bob");
        long carol = seedUser("carol");
        long alice = seedUser("alice");
        new BoardMentionHandler().handle(ctx("board.mention", null,
                mentionPayload("alice", List.of("bob", "carol"))));
        assertEquals(1, inAppOf(bob), "被 @ 的人收到");
        assertEquals(1, inAppOf(carol), "名单里每个人都收到");
        assertEquals(0, inAppOf(alice), "作者自己不进箱");
        java.util.Map<String, Object> msg = db.one(
                "select category, target_type as \"targetType\", target_id as \"targetId\" from me_message"
                        + " where recipient_id = ?", List.of(bob));
        assertEquals("board.mentioned", msg.get("category"));
        assertEquals("todo", msg.get("targetType"), "点开要能跳回卡片");
        assertEquals("31", String.valueOf(msg.get("targetId")));
    }

    @Test
    void selfMentionDoesNotNotify() {
        long alice = seedUser("alice");
        new BoardMentionHandler().handle(ctx("board.mention", null, mentionPayload("alice", List.of("alice"))));
        assertEquals(0, inAppOf(alice), "自己 @ 自己不发");
    }

    @Test
    void unknownMentionIsSkipped() {
        long bob = seedUser("bob");
        new BoardMentionHandler().handle(ctx("board.mention", null,
                mentionPayload("alice", List.of("bob", "nobody"))));
        assertEquals(1, inAppOf(bob), "认得出的人照发");
        assertEquals(1, db.count("select count(*) from me_message", List.of()), "认不出的不发");
    }

    @Test
    void mentionRespectsInAppPreference() {
        long bob = seedUser("bob");
        db.insert("insert into me_message_pref (user_id, category, inapp, email) values (?, ?, 0, 0)",
                Arrays.asList(bob, "board.mentioned"));
        new BoardMentionHandler().handle(ctx("board.mention", null, mentionPayload("alice", List.of("bob"))));
        assertEquals(0, inAppOf(bob), "收件人关掉了该类别的站内消息");
    }

    @Test
    void mentionWithoutListWritesNothing() {
        seedUser("bob");
        new BoardMentionHandler().handle(ctx("board.mention", null, mentionPayload("alice", List.of())));
        assertEquals(0, db.count("select count(*) from me_message", List.of()), "空名单不发");
    }

    // ---------- 外发出口：类别订阅 × 渠道作用域，三个处理器共用（S-206 第四批）----------

    @Test
    void finishedExecutionGoesOutboundByCategory() {
        long allEvents = seedChannel("全收");
        long onlyDefects = seedChannel("只收缺陷");
        seedRule(onlyDefects, "defect.created");
        seedUser("alice");

        new ExecutionNotifyHandler().handle(ctx("perf.execution.changed", null, executionPayload("DONE", "alice")));
        assertEquals(1, recordsOf(allEvents), "零订阅渠道照收外发");
        assertTrue(recordMessageOf(allEvents).startsWith("[执行]"),
                "外发正文与站内同一份：" + recordMessageOf(allEvents));
        assertEquals(0, recordsOf(onlyDefects), "未订「压测完成」的渠道收不到");

        new ExecutionNotifyHandler().handle(ctx("perf.execution.changed", null, executionPayload("RUNNING", "alice")));
        assertEquals(1, recordsOf(allEvents), "非「完成」状态不外发");
    }

    @Test
    void executionOutboundDoesNotDependOnRecipient() {
        long channel = seedChannel("全收");
        // 用户名对不上用户表：站内不发，但渠道订阅的是**事件类别**，照发
        new ExecutionNotifyHandler().handle(ctx("perf.execution.changed", null, executionPayload("DONE", "nobody")));
        assertEquals(0, db.count("select count(*) from me_message", List.of()), "认不出执行人＝不发站内");
        assertEquals(1, recordsOf(channel), "外发与收件人无关");
    }

    @Test
    void mentionGoesOutboundByCategory() {
        long allEvents = seedChannel("全收");
        long onlyDefects = seedChannel("只收缺陷");
        seedRule(onlyDefects, "defect.created");

        new BoardMentionHandler().handle(ctx("board.mention", null, mentionPayload("alice", List.of("nobody"))));
        assertEquals(1, recordsOf(allEvents), "零订阅渠道照收外发");
        assertTrue(recordMessageOf(allEvents).startsWith("[待办]"),
                "外发正文与站内同一份：" + recordMessageOf(allEvents));
        assertEquals(0, recordsOf(onlyDefects), "未订「待办提及」的渠道收不到");
    }

    @Test
    void outboundRespectsChannelScope() {
        long pay = seedScopedChannel("本项目", "PROJECT", 7L, null);
        long other = seedScopedChannel("别的项目", "PROJECT", 8L, null);
        long perfOnly = seedScopedChannel("本项目只收性能", "PROJECT", 7L, "performance");

        // 待办提及：项目 7 / functional
        new BoardMentionHandler().handle(ctx("board.mention", null, mentionPayload("alice", List.of())));
        assertEquals(1, recordsOf(pay), "同级项目且不限类型＝命中");
        assertEquals(0, recordsOf(other), "别的项目不命中");
        assertEquals(0, recordsOf(perfOnly), "工作类型不符不命中");

        // 压测完成：项目 7 / performance
        new ExecutionNotifyHandler().handle(ctx("perf.execution.changed", null, executionPayload("DONE", "alice")));
        assertEquals(2, recordsOf(pay));
        assertEquals(1, recordsOf(perfOnly), "类型对上＝命中");
        assertEquals(0, recordsOf(other));
    }
}
