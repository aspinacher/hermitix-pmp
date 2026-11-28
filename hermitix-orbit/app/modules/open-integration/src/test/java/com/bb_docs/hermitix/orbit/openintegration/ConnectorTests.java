package com.bb_docs.hermitix.orbit.openintegration;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 外部连接器家族（{@link ConnectorList} / {@link ConnectorCreate} / {@link ConnectorUpdate} /
 * {@link ConnectorDelete} / {@link ConnectorTest}）。
 *
 * <p>钉的是三件事：① <b>配置里的密钥不外泄</b>（列表回显遮罩）；
 * ② <b>连通性测试不真发外呼</b>（只做本地体检——平台级管理域不能变成任意地址探测器）；
 * ③ <b>唯一键是「类型」一列</b>（契约 {@code uk_类型}：同类型只允许一条连接配置）。</p>
 *
 * @author aspinacher
 * @since 2026-11-28
 */
class ConnectorTests extends OpenTestBase {

    /** 创建连接器：类型 / 名称 / 端点 / 配置。 */
    @Test
    void createStoresConnector() {
        Map<String, Object> created = data(new ConnectorCreate().handle(context("POST",
                body("type", "JIRA", "name", "生产环境", "endpoint", "https://jira.example.com",
                        "config", body("project", "ABC", "token", "s3cr3t")))));

        assertNotNull(created.get("id"));
        assertEquals("JIRA", created.get("type"));
        assertEquals("生产环境", created.get("name"));
        assertEquals("https://jira.example.com", created.get("endpoint"));

        Map<String, Object> row = db.one("select type, name, endpoint_url as \"endpointUrl\", config from m05_connector where id = ?",
                List.of(created.get("id")));
        assertNotNull(row);
        assertEquals("https://jira.example.com", row.get("endpointUrl"));
    }

    /** 列表回显：配置里的密钥键遮罩成星号，明文不出现在任何字段。 */
    @Test
    void listMasksSecretsInConfig() {
        new ConnectorCreate().handle(context("POST", body("type", "JIRA", "name", "生产环境",
                "endpoint", "https://jira.example.com",
                "config", body("project", "ABC", "token", "s3cr3t"))));

        List<Map<String, Object>> listed = rows(new ConnectorList().handle(context("GET", null)));

        assertEquals(1, listed.size());
        @SuppressWarnings("unchecked")
        Map<String, Object> config = (Map<String, Object>) listed.get(0).get("config");
        assertEquals("ABC", config.get("project"), "非敏感项照常回显");
        assertEquals("******", config.get("token"), "敏感项遮罩");
        assertEquals(Boolean.TRUE, listed.get(0).get("enabled"), "启停以布尔回显");
        assertEquals("https://jira.example.com", listed.get(0).get("endpoint"), "端点地址回显");
    }

    /** 唯一键是「类型」一列（契约 uk_类型）：同类型不可重复，与名称无关。 */
    @Test
    void uniquenessIsTypeAlone() {
        assertEquals(0, code(new ConnectorCreate().handle(context("POST",
                body("type", "JIRA", "name", "生产环境", "endpoint", "https://a.example.com")))));

        Object duplicated = new ConnectorCreate().handle(context("POST",
                body("type", "JIRA", "name", "完全不同的名字", "endpoint", "https://b.example.com")));
        assertEquals(1005, code(duplicated), "同类型不可重复（唯一键只有类型一列）");

        assertEquals(0, code(new ConnectorCreate().handle(context("POST",
                body("type", "GITLAB", "name", "主干", "endpoint", "https://c.example.com")))),
                "不同类型可共存");
    }

    /** 更新：只改请求体里出现的字段；config 带了即整体替换。 */
    @Test
    void updateAppliesOnlyGivenFields() {
        Map<String, Object> created = data(new ConnectorCreate().handle(context("POST",
                body("type", "JIRA", "name", "生产环境", "endpoint", "https://jira.example.com",
                        "config", body("project", "ABC")))));
        String id = (String) created.get("id");

        Map<String, Object> updated = data(new ConnectorUpdate().handle(
                contextWithId("PUT", body("name", "生产环境（改名）"), id)));
        assertEquals("生产环境（改名）", updated.get("name"));
        assertEquals("JIRA", updated.get("type"), "未带的字段保持原值");
        assertEquals("https://jira.example.com", updated.get("endpoint"), "端点地址保持原值");

        Map<String, Object> row = db.one("select config from m05_connector where id = ?", List.of(id));
        assertNotNull(row.get("config"), "未带 config 时原配置保留");
    }

    /** 更新时改成别人已占用的类型 ⇒ 1005。 */
    @Test
    void updateRejectsTakenType() {
        new ConnectorCreate().handle(context("POST", body("type", "JIRA", "name", "生产环境",
                "endpoint", "https://a.example.com")));
        Map<String, Object> mine = data(new ConnectorCreate().handle(context("POST", body("type", "GITLAB",
                "name", "主干", "endpoint", "https://b.example.com"))));

        Object envelope = new ConnectorUpdate().handle(contextWithId("PUT",
                body("type", "JIRA"), (String) mine.get("id")));
        assertEquals(1005, code(envelope), "改成已被占用的类型应被拒");
    }

    /** 删除连接器。 */
    @Test
    void deleteRemovesConnector() {
        Map<String, Object> created = data(new ConnectorCreate().handle(context("POST",
                body("type", "JIRA", "name", "生产环境", "endpoint", "https://a.example.com"))));

        assertEquals(0, code(new ConnectorDelete().handle(contextWithId("DELETE", null, (String) created.get("id")))));
        assertEquals(0L, db.count("select count(1) as c from m05_connector"));
    }

    /**
     * 连通性测试：<b>只做本地体检，不发起真实外呼</b>。
     *
     * <p>这是本端点最要紧的约束：它若真去连地址，就成了「有该权限的人可探任意地址」的后门。</p>
     */
    @Test
    void testEndpointDoesNotProbeRealNetwork() {
        Map<String, Object> created = data(new ConnectorCreate().handle(context("POST",
                body("type", "JIRA", "name", "生产环境", "endpoint", "https://jira.example.com",
                        "config", body("project", "ABC")))));

        Map<String, Object> result = data(new ConnectorTest().handle(
                contextWithId("POST", null, (String) created.get("id"))));

        assertEquals(Boolean.FALSE, result.get("probed"), "明确标注未发起真实请求");
        assertTrue(String.valueOf(result.get("note")).contains("不发起"), "回显里说清没发请求");
        assertNotNull(result.get("request"), "仍给出将要发起的请求形态（供自行发起）");
        assertNotNull(result.get("message"), "给一句人读的结论（页面直接显示它）");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> checks = (List<Map<String, Object>>) result.get("checks");
        assertFalse(checks.isEmpty(), "给出逐项体检结果");
    }

    /** 配置里有未替换的占位符 ⇒ 体检不通过（发出去也必然失败）。 */
    @Test
    void testEndpointFlagsUnresolvedPlaceholders() {
        Map<String, Object> created = data(new ConnectorCreate().handle(context("POST",
                body("type", "JIRA", "name", "生产环境", "endpoint", "https://jira.example.com",
                        "config", body("project", "{{PROJECT_KEY}}")))));

        Map<String, Object> result = data(new ConnectorTest().handle(
                contextWithId("POST", null, (String) created.get("id"))));

        assertEquals(Boolean.FALSE, result.get("ok"), "占位符没替换 ⇒ 体检不通过");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> checks = (List<Map<String, Object>>) result.get("checks");
        assertTrue(checks.stream().anyMatch(c -> "占位符已替换".equals(c.get("name")) && Boolean.FALSE.equals(c.get("ok"))));
    }

    /** 测试端点对不存在的连接器 ⇒ 1004；对非法路径参数 ⇒ 1001。 */
    @Test
    void testEndpointValidatesInput() {
        assertEquals(1004, code(new ConnectorTest().handle(contextWithId("POST", null, OpenIds.next()))));
        assertEquals(1001, code(new ConnectorTest().handle(contextWithId("POST", null, "bad-id"))));
    }

    /** 创建连接器的入参校验。 */
    @Test
    void createValidatesInput() {
        assertEquals(1001, code(new ConnectorCreate().handle(context("POST",
                body("name", "无类型", "endpoint", "https://a.example.com")))), "类型必填");
        assertEquals(1001, code(new ConnectorCreate().handle(context("POST",
                body("type", "JIRA", "endpoint", "https://a.example.com")))), "名称必填");
        assertEquals(1001, code(new ConnectorCreate().handle(context("POST",
                body("type", "JIRA", "name", "生产环境", "endpoint", "ftp://a")))), "端点形态");
    }
}
