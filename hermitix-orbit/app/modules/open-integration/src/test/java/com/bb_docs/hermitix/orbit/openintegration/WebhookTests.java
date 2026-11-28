package com.bb_docs.hermitix.orbit.openintegration;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Webhook 订阅家族（{@link WebhookList} / {@link WebhookCreate} / {@link WebhookUpdate} /
 * {@link WebhookDelete} / {@link WebhookDeliveryList}）。
 *
 * <p>钉的是三件事：① <b>唯一键是「（事件类型, URL）」</b>——同一组事件不能重复订阅到同一地址；
 * ② <b>事件集合规范化</b>——{@code ["b","a"]} 与 {@code ["a","b"]} 是同一件事，查重必须认出来；
 * ③ <b>secret 明文只此一次</b>，读口只给掩码。</p>
 *
 * @author aspinacher
 * @since 2026-11-28
 */
class WebhookTests extends OpenTestBase {

    /** 创建订阅：明文 secret 只在响应里出现一次，库里只有哈希。 */
    @Test
    void createReturnsSecretOnceAndStoresOnlyHash() {
        Map<String, Object> created = data(new WebhookCreate().handle(context("POST",
                body("name", "缺陷系统同步", "url", "https://ci.example.com/hook",
                        "events", List.of("defect.changed")))));

        String secret = (String) created.get("secret");
        assertNotNull(secret, "创建响应必须带明文 secret");
        assertTrue(secret.startsWith("hbs_"), "secret 带用途前缀");

        Map<String, Object> row = db.one("select secret_hash, secret_prefix from m05_webhook_subscription where id = ?",
                List.of(created.get("id")));
        assertNotNull(row);
        assertEquals(OpenSupport.hashSecret(secret), row.get("secret_hash"), "库里存哈希");
        assertNotEquals(secret, row.get("secret_hash"), "库里不能有明文");
    }

    /** 唯一键：同一事件类型不得对同一 URL 订阅两次（否则该事件被投递两遍）。 */
    @Test
    void duplicateEventOnSameUrlIsRejected() {
        Map<String, Object> body = body("name", "缺陷系统同步", "url", "https://ci.example.com/hook",
                "events", List.of("defect.changed", "board.mention"));
        assertEquals(0, code(new WebhookCreate().handle(context("POST", body))), "第一次成功");

        Object duplicated = new WebhookCreate().handle(context("POST", body));
        assertEquals(1005, code(duplicated), "同 URL 同事件重复订阅应被拒");
    }

    /** 同一 URL 上，事件集合**不相交**的两条订阅可以共存（各订阅各的事件）。 */
    @Test
    void disjointEventSetsOnSameUrlAreAllowed() {
        assertEquals(0, code(new WebhookCreate().handle(context("POST", body("name", "缺陷", "url", "https://ci.example.com/hook",
                "events", List.of("defect.changed"))))), "先订阅缺陷变更");
        assertEquals(0, code(new WebhookCreate().handle(context("POST", body("name", "提及", "url", "https://ci.example.com/hook",
                "events", List.of("board.mention"))))), "同一地址可再订阅不相交的事件");
    }

    /** 事件集合规范化：顺序不同、重复项不同 ⇒ 同一件事，查重要认出来。 */
    @Test
    void eventSetIsNormalizedBeforeUniquenessCheck() {
        new WebhookCreate().handle(context("POST", body("name", "混合", "url", "https://ci.example.com/hook",
                "events", List.of("board.mention", "defect.changed"))));

        // 同样的事件，顺序颠倒 + 多一个重复项 ⇒ 仍是同一组
        Object duplicated = new WebhookCreate().handle(context("POST", body("name", "混合", "url", "https://ci.example.com/hook",
                "events", List.of("defect.changed", "board.mention", "defect.changed"))));
        assertEquals(1005, code(duplicated), "事件集合规范化后才比唯一键");

        // 落到库里的是规范化后的形态
        Map<String, Object> row = db.one("select event_types from m05_webhook_subscription");
        assertEquals("board.mention,defect.changed", row.get("event_types"), "库内存规范化形态（去重 + 字典序）");
    }

    /** 不同 URL 可订阅同一组事件（唯一键是「（事件类型, URL)」的组合，不是单列）。 */
    @Test
    void sameEventsOnDifferentUrlAreAllowed() {
        assertEquals(0, code(new WebhookCreate().handle(context("POST",
                body("name", "A", "url", "https://a.example.com/hook", "events", List.of("defect.changed"))))));
        assertEquals(0, code(new WebhookCreate().handle(context("POST",
                body("name", "B", "url", "https://b.example.com/hook", "events", List.of("defect.changed"))))),
                "URL 不同即可共存");
    }

    /**
     * <b>空事件集合＝订阅全部事件</b>（同 notification 渠道「不选＝收全部」口径）。
     *
     * <p>空集合与同一 URL 下任何其它订阅都冲突：全部 ⊇ 具体 ⇒ 那个具体事件会被投两遍。</p>
     */
    @Test
    void emptyEventSetMeansSubscribeAllAndConflictsWithEverything() {
        assertEquals(0, code(new WebhookCreate().handle(context("POST",
                body("name", "全量", "url", "https://all.example.com/hook", "events", List.of())))),
                "空数组不是「没填」，而是订阅全部事件");

        // 与「订阅全部」撞车 ⇒ 拒
        Object clash = new WebhookCreate().handle(context("POST",
                body("name", "具体", "url", "https://all.example.com/hook", "events", List.of("defect.changed"))));
        assertEquals(1005, code(clash), "订阅全部与具体订阅同地址 ⇒ 事件会投两遍");

        // 反过来：已有具体订阅时，订阅全部也撞车
        new WebhookCreate().handle(context("POST",
                body("name", "具体", "url", "https://other.example.com/hook", "events", List.of("defect.changed"))));
        Object clash2 = new WebhookCreate().handle(context("POST",
                body("name", "全量", "url", "https://other.example.com/hook", "events", List.of())));
        assertEquals(1005, code(clash2), "订阅全部与已有的具体订阅同地址 ⇒ 同样撞车");
    }

    /** 列表回显：事件集合是数组、secret 是掩码、无明文；名称也在（页面按名检索）。 */
    @Test
    void listReturnsEventArrayAndMaskedSecret() {
        Map<String, Object> created = data(new WebhookCreate().handle(context("POST",
                body("name", "缺陷系统同步", "url", "https://ci.example.com/hook",
                        "events", List.of("defect.changed")))));
        String secret = (String) created.get("secret");

        List<Map<String, Object>> listed = rows(new WebhookList().handle(context("GET", null)));

        assertEquals(1, listed.size());
        Map<String, Object> row = listed.get(0);
        assertEquals(List.of("defect.changed"), row.get("events"), "事件集合以数组回显，前端可直接用");
        assertEquals("缺陷系统同步", row.get("name"), "名称回显（页面按名检索）");
        assertEquals(Boolean.TRUE, row.get("enabled"), "启停以布尔回显");
        assertTrue(String.valueOf(row.get("maskedSecret")).contains("******"));
        for (Object value : row.values()) {
            assertNotEquals(secret, value, "列表任何字段都不得是明文 secret");
        }
    }

    /** 更新：只改请求体里出现的字段；事件集合改动要重过唯一键。 */
    @Test
    void updateAppliesOnlyGivenFields() {
        Map<String, Object> created = data(new WebhookCreate().handle(context("POST",
                body("name", "缺陷系统同步", "url", "https://ci.example.com/hook",
                        "events", List.of("defect.changed")))));
        String id = (String) created.get("id");

        Map<String, Object> updated = data(new WebhookUpdate().handle(
                contextWithId("PUT", body("enabled", false), id)));
        assertEquals(Boolean.FALSE, updated.get("enabled"), "停用生效");
        assertEquals("https://ci.example.com/hook", updated.get("url"), "未带的字段保持原值");
        assertEquals("缺陷系统同步", updated.get("name"), "未带的名称保持原值");

        // 改成别的 URL 上的同一组事件：允许
        assertEquals(0, code(new WebhookUpdate().handle(contextWithId("PUT",
                body("url", "https://other.example.com/hook"), id))), "换 URL 不撞唯一键");
    }

    /** 更新时改事件集合撞上别人的订阅 ⇒ 1005（改的是自己，故排除自身）。 */
    @Test
    void updateRejectsEventSetOwnedByAnotherSubscription() {
        // 别人先订阅了同一地址上的 defect.changed
        new WebhookCreate().handle(context("POST", body("name", "别人的", "url", "https://a.example.com/hook",
                "events", List.of("defect.changed"))));
        Map<String, Object> mine = data(new WebhookCreate().handle(context("POST", body("name", "我的", "url", "https://a.example.com/hook",
                "events", List.of("board.mention")))));

        // 我要把自己的事件集合改成与别人重叠 ⇒ 拒
        Object envelope = new WebhookUpdate().handle(contextWithId("PUT",
                body("events", List.of("defect.changed")), (String) mine.get("id")));
        assertEquals(1005, code(envelope), "撞上别人的订阅应被拒");
    }

    /** 删除订阅连带清其投递流水（零外键 ⇒ 自己收拾孤儿行）。 */
    @Test
    void deleteAlsoRemovesDeliveries() {
        Map<String, Object> created = data(new WebhookCreate().handle(context("POST",
                body("name", "缺陷系统同步", "url", "https://ci.example.com/hook",
                        "events", List.of("defect.changed")))));
        String id = (String) created.get("id");
        db.execute("insert into m05_webhook_delivery (id, subscription_id, event_type, status, create_time) "
                        + "values (?, ?, ?, 'pending', '2026-11-28 10:00:00')",
                List.of(OpenIds.next(), id, "defect.changed"));

        assertEquals(1L, db.count("select count(1) as c from m05_webhook_delivery"), "插入流水成功");

        assertEquals(0, code(new WebhookDelete().handle(contextWithId("DELETE", null, id))));
        assertEquals(0L, db.count("select count(1) as c from m05_webhook_delivery"), "投递流水一并清掉");
        assertEquals(0L, db.count("select count(1) as c from m05_webhook_subscription"), "订阅已删");
    }

    /** 投递日志：服务端分页，且只读本订阅的流水。 */
    @Test
    void deliveryListIsPagedAndScopedToSubscription() {
        Map<String, Object> created = data(new WebhookCreate().handle(context("POST",
                body("name", "缺陷系统同步", "url", "https://ci.example.com/hook",
                        "events", List.of("defect.changed")))));
        String id = (String) created.get("id");
        for (int i = 0; i < 3; i++) {
            db.execute("insert into m05_webhook_delivery (id, subscription_id, event_type, status, http_status, "
                            + "duration_ms, create_time) values (?, ?, ?, 'success', 200, 12, '2026-11-28 10:0" + i + ":00')",
                    List.of(OpenIds.next(), id, "defect.changed"));
        }
        // 别的订阅的流水：不该被列进来
        Map<String, Object> other = data(new WebhookCreate().handle(context("POST",
                body("name", "别的", "url", "https://other.example.com/hook", "events", List.of("board.mention")))));
        db.execute("insert into m05_webhook_delivery (id, subscription_id, event_type, status, create_time) "
                        + "values (?, ?, ?, 'pending', '2026-11-28 11:00:00')",
                List.of(OpenIds.next(), other.get("id"), "board.mention"));

        Map<String, Object> page = data(new WebhookDeliveryList().handle(contextWithId("GET", null, id)));
        List<Map<String, Object>> list = pageRows(new WebhookDeliveryList().handle(contextWithId("GET", null, id)));
        assertEquals(3, list.size(), "只列本订阅的三条流水");
        assertEquals(3L, ((Number) page.get("total")).longValue());
        assertTrue(list.stream().allMatch(r -> id.equals(r.get("subscriptionId"))), "不串别的订阅");
    }

    /** 投递日志的行字段名与页面一致（attempt / latencyMs / createdAt / errorMessage）。 */
    @Test
    void deliveryRowsUseFrontendFieldNames() {
        Map<String, Object> created = data(new WebhookCreate().handle(context("POST",
                body("name", "缺陷系统同步", "url", "https://ci.example.com/hook",
                        "events", List.of("defect.changed")))));
        String id = (String) created.get("id");
        db.execute("insert into m05_webhook_delivery (id, subscription_id, event_type, status, retry_count, "
                        + "response_summary, http_status, duration_ms, create_time) "
                        + "values (?, ?, ?, 'failed', 2, '上游 500', 500, 87, '2026-11-28 10:00:00')",
                List.of(OpenIds.next(), id, "defect.changed"));

        List<Map<String, Object>> list = pageRows(new WebhookDeliveryList().handle(contextWithId("GET", null, id)));
        assertEquals(1, list.size());
        Map<String, Object> row = list.get(0);
        assertEquals(3, ((Number) row.get("attempt")).intValue(), "第几次尝试（库列 retry_count=2 ⇒ 第 3 次）");
        assertEquals(87, ((Number) row.get("latencyMs")).intValue(), "耗时 ms");
        assertEquals(500, ((Number) row.get("httpStatus")).intValue(), "上游状态码");
        assertEquals("上游 500", row.get("errorMessage"), "失败原因");
        assertNotNull(row.get("createdAt"), "投递时间");
        assertFalse(row.containsKey("retryCount"), "旧字段名不残留（避免两套口径并存）");
    }

    /** 投递日志：订阅不存在 ⇒ 1004（空列表会让人误以为「没投过」）。 */
    @Test
    void deliveryListOfMissingSubscriptionIsNotFound() {
        Object envelope = new WebhookDeliveryList().handle(contextWithId("GET", null, OpenIds.next()));
        assertEquals(1004, code(envelope));
    }

    /** 创建订阅的入参校验：名称必填、地址形态、事件类型码形态。 */
    @Test
    void createValidatesInput() {
        assertEquals(1001, code(new WebhookCreate().handle(context("POST",
                body("url", "https://x/hook", "events", List.of("defect.changed"))))), "名称必填");
        assertEquals(1001, code(new WebhookCreate().handle(context("POST",
                body("name", "X", "url", "ftp://x/hook", "events", List.of("defect.changed"))))), "地址形态");
        assertEquals(1001, code(new WebhookCreate().handle(context("POST",
                body("name", "X", "url", "https://x/hook", "events", List.of("DefectChanged"))))), "事件码形态");
        assertEquals(1001, code(new WebhookCreate().handle(context("POST",
                body("name", "X", "url", "https://x/hook")))), "events 必须是数组");
    }
}
