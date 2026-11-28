package com.bb_docs.hermitix.orbit.openintegration;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * API 客户端密钥家族（{@link ApiKeyList} / {@link ApiKeyIssue} / {@link ApiKeyRevoke}）：
 * 签发 → 列表遮罩 → 吊销，外加轮换与非法入参。
 *
 * <p>钉的是三件事：① <b>明文 secret 只在签发响应里出现一次</b>（之后任何读口都取不回，这是本域最要紧的约束）；
 * ② <b>吊销不删行</b>（留痕 + 名字不回收）；③ <b>轮换＝签发新键＋旧键置废</b>（且新旧同名会撞唯一键，故名字要能派生）。</p>
 *
 * @author aspinacher
 * @since 2026-11-28
 */
class ApiKeyTests extends OpenTestBase {

    /** 签发 → 响应带明文 secret，且库里只有哈希。 */
    @Test
    void issueReturnsPlainSecretOnceAndStoresOnlyHash() {
        Map<String, Object> issued = data(new ApiKeyIssue().handle(context("POST", body("name", "构建机"))));

        String secret = (String) issued.get("secret");
        assertNotNull(secret, "签发响应必须带明文 secret");
        assertTrue(secret.startsWith("hbx_"), "secret 带用途前缀，便于在日志里认出是哪类密钥");

        // 库里存的是哈希，不是明文
        Map<String, Object> row = db.one("select key_hash, key_prefix from m05_api_key where id = ?",
                List.of(issued.get("id")));
        assertNotNull(row, "密钥已落库");
        assertEquals(OpenSupport.hashSecret(secret), row.get("key_hash"), "库里存的是 SHA-256 哈希");
        assertNotEquals(secret, row.get("key_hash"), "库里不能出现明文");
    }

    /** 列表只回显前缀与掩码，**不回显明文**（明文只有签发那一次有）。 */
    @Test
    void listMasksSecretAndNeverReturnsPlaintext() {
        Map<String, Object> issued = data(new ApiKeyIssue().handle(context("POST", body("name", "构建机"))));
        String secret = (String) issued.get("secret");

        List<Map<String, Object>> listed = rows(new ApiKeyList().handle(context("GET", null)));

        assertEquals(1, listed.size());
        Map<String, Object> row = listed.get(0);
        assertEquals("构建机", row.get("name"));
        assertEquals("active", row.get("status"));
        assertTrue(String.valueOf(row.get("maskedSecret")).contains("******"), "回显是掩码串");
        assertNotNull(row.get("keyPrefix"), "带前缀，便于认出是哪一把");
        for (Object value : row.values()) {
            assertNotEquals(secret, value, "列表任何字段都不得是明文 secret");
        }
    }

    /** 吊销：状态置 revoked，**行仍在**（留痕，且名字不回收）。 */
    @Test
    void revokeMarksRevokedAndKeepsRow() {
        Map<String, Object> issued = data(new ApiKeyIssue().handle(context("POST", body("name", "构建机"))));
        String id = (String) issued.get("id");

        Map<String, Object> revoked = data(new ApiKeyRevoke().handle(contextWithId("DELETE", null, id)));

        assertEquals("revoked", revoked.get("status"));
        Map<String, Object> row = db.one("select status from m05_api_key where id = ?", List.of(id));
        assertNotNull(row, "吊销不删行（留痕）");
        assertEquals("revoked", row.get("status"));
    }

    /** 重复吊销同一把钥匙 → 明确报错，不静默成功（调用方要知道自己没在改状态）。 */
    @Test
    void revokingTwiceReportsConflict() {
        Map<String, Object> issued = data(new ApiKeyIssue().handle(context("POST", body("name", "构建机"))));
        String id = (String) issued.get("id");
        new ApiKeyRevoke().handle(contextWithId("DELETE", null, id));

        Object envelope = new ApiKeyRevoke().handle(contextWithId("DELETE", null, id));
        assertEquals(1006, code(envelope), "重复吊销回业务错误");
    }

    /** 轮换：旧键置 deprecated（不是 revoked，仍可查），新键 active 且带新 secret。 */
    @Test
    void rotateIssuesNewKeyAndDeprecatesOld() {
        Map<String, Object> issued = data(new ApiKeyIssue().handle(context("POST", body("name", "构建机"))));
        String oldId = (String) issued.get("id");

        Map<String, Object> result = data(new ApiKeyRevoke().handle(
                contextWithId("DELETE", body("rotate", true), oldId)));

        assertEquals("deprecated", result.get("status"), "旧键让位但仍可查");
        @SuppressWarnings("unchecked")
        Map<String, Object> newKey = (Map<String, Object>) result.get("newKey");
        assertNotNull(newKey.get("secret"), "轮换同样要给出一次明文 secret");
        assertEquals("active", newKey.get("status"));
        // 明文既在顶层也在 newKey 里：页面两种取法（issued.secret / issued.newKey.secret）都认
        assertNotNull(result.get("secret"), "顶层也带明文 secret（页面按 issued.secret 取）");

        // 两把钥匙都在库里：旧的 deprecated、新的 active
        Map<String, Object> oldRow = db.one("select status from m05_api_key where id = ?", List.of(oldId));
        Map<String, Object> newRow = db.one("select status from m05_api_key where id = ?", List.of(newKey.get("id")));
        assertEquals("deprecated", oldRow.get("status"));
        assertEquals("active", newRow.get("status"));
    }

    /** 轮换时新键的名字不能与旧键相同（名称是唯一键）⇒ 派生一个带序号的。 */
    @Test
    void rotateDerivesDistinctNameForNewKey() {
        Map<String, Object> issued = data(new ApiKeyIssue().handle(context("POST", body("name", "构建机"))));
        String oldId = (String) issued.get("id");

        Map<String, Object> result = data(new ApiKeyRevoke().handle(
                contextWithId("DELETE", body("rotate", true), oldId)));

        @SuppressWarnings("unchecked")
        Map<String, Object> newKey = (Map<String, Object>) result.get("newKey");
        assertNotEquals("构建机", newKey.get("name"), "新键名字必须与旧键不同（名称全局唯一）");
        assertTrue(String.valueOf(newKey.get("name")).startsWith("构建机"), "派生名沿用旧名前缀，便于人认得出是同一把的继任者");
    }

    /** 轮换可显式指定新名字；指定的名字已被占用 ⇒ 报错而非静默改写。 */
    @Test
    void rotateAcceptsExplicitNameAndRejectsTakenOne() {
        Map<String, Object> first = data(new ApiKeyIssue().handle(context("POST", body("name", "构建机"))));
        data(new ApiKeyIssue().handle(context("POST", body("name", "已占用"))));

        Object taken = new ApiKeyRevoke().handle(contextWithId("DELETE", body("rotate", true, "name", "已占用"), (String) first.get("id")));
        assertEquals(1005, code(taken), "占用中的名字不可用");

        Object ok = new ApiKeyRevoke().handle(contextWithId("DELETE", body("rotate", true, "name", "新名字"), (String) first.get("id")));
        assertEquals(0, code(ok), "未占用的名字可用");
    }

    /**
     * 带了「权限范围」（scopes）⇒ **不报错**，但明确告知未生效。
     *
     * <p>冻结契约的密钥表没有范围列，故填了也不会落库；此处钉住「照收不误 + 明说未生效」，
     * 免得将来有人以为填了就有范围限制（那是更危险的沉默）。</p>
     */
    @Test
    void scopesIsAcceptedButReportedAsNotApplied() {
        Map<String, Object> issued = data(new ApiKeyIssue().handle(context("POST",
                body("name", "带范围的密钥", "scopes", "open:api-key:manage projects:read"))));

        assertEquals(0, code(new ApiKeyIssue().handle(context("POST",
                body("name", "另一个", "scopes", "x")))), "带 scopes 不该报错");
        assertEquals(Boolean.FALSE, issued.get("scopesApplied"), "明确告知范围未生效");
        assertNotNull(issued.get("scopesNotice"), "给出人读的说明");
    }

    /** 非法路径参数（不是合法 ULID）⇒ 1001，不当 500。 */
    @Test
    void invalidPathIdIsRejected() {
        Object envelope = new ApiKeyRevoke().handle(contextWithId("DELETE", null, "not-a-ulid"));
        assertEquals(1001, code(envelope), "非法路径参数回参数错误");
        assertTrue(message(envelope).contains("标识"), "错误消息说清是标识不对");
    }

    /** 不存在的 id ⇒ 1004（不是「吊销成功」也不是 500）。 */
    @Test
    void missingKeyIsNotFound() {
        Object envelope = new ApiKeyRevoke().handle(contextWithId("DELETE", null, OpenIds.next()));
        assertEquals(1004, code(envelope));
    }

    /** 签发的名称不能为空 / 不能重复（唯一键查重要给可读错误，不是 500）。 */
    @Test
    void issueValidatesName() {
        assertEquals(1001, code(new ApiKeyIssue().handle(context("POST", body("name", "   ")))), "空名称");

        new ApiKeyIssue().handle(context("POST", body("name", "构建机")));
        Object duplicated = new ApiKeyIssue().handle(context("POST", body("name", "构建机")));
        assertEquals(1005, code(duplicated), "同名密钥");
    }

    /** ULID 形态与单调性：26 位 Crockford Base32，同毫秒内递增。 */
    @Test
    void ulidIsWellFormedAndIncreasing() {
        String first = OpenIds.next();
        String second = OpenIds.next();

        assertEquals(26, first.length());
        assertTrue(OpenSupport.isUlid(first), "生成的 id 是合法 ULID");
        assertTrue(OpenSupport.isUlid(second));
        assertTrue(first.compareTo(second) < 0, "同毫秒内也递增（否则列表排序会跳）");
        assertNull(null);
    }
}
