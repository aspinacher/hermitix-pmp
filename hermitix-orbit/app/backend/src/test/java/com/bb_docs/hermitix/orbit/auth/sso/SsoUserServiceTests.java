package com.bb_docs.hermitix.orbit.auth.sso;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SSO 用户落库 {@link SsoUserService}：真 SQLite（内核 schema）+ 真 SQL 目录，直调静态方法。
 *
 * <p>钉的是「外部身份 → 本地 `sys_user` 行」的四步顺序：**已链接直接用**（同一外部身份不会每次
 * 都建号）→ 按**用户名 / 邮箱**认领已有账号并**补一条链接** → 允许自动建号时建一个**无角色**的新号
 * （随机口令，授权交给管理员）→ 建完链接以免下次重复。另钉两条安全语义：
 * **本地已开二步验证的账号不被 SSO 降级**、**停用 / 删除的账号解析为 null**（不放行）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class SsoUserServiceTests {

    private static final long PROVIDER = 3L;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText(SqlCatalog.KERNEL_SOURCE, Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("sso-user-service-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("sso.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from sys_user_identity");
        db.execute("delete from sys_user");
    }

    // ── 外部 id ────────────────────────────────────────────────────────

    @Test
    void blankExternalIdResolvesToNull() {
        assertNull(resolve(null, "alice", "a@x.com", true), "没有外部 id 就无从映射");
        assertNull(resolve("", "alice", "a@x.com", true));
    }

    // ── ① 已链接 ───────────────────────────────────────────────────────

    @Test
    void existingLinkIsReusedWithoutCreatingAnything() {
        long userId = insertUser("alice", "a@x.com", 1);
        link(PROVIDER, "ext-1", userId);

        SsoUserService.Resolved resolved = resolve("ext-1", "someone-else", "other@x.com", true);

        assertNotNull(resolved);
        assertEquals(userId, resolved.userId());
        assertEquals("alice", resolved.username());
        assertEquals(1, userCount(), "已有链接时不该再建号");
    }

    @Test
    void linkedButDisabledUserResolvesToNull() {
        long userId = insertUser("alice", "a@x.com", 0);
        link(PROVIDER, "ext-1", userId);

        assertNull(resolve("ext-1", "alice", "a@x.com", true), "停用的账号不放行");
    }

    // ── ② 认领已有账号 ─────────────────────────────────────────────────

    @Test
    void claimsExistingUserByUsernameAndRecordsTheLink() {
        long userId = insertUser("alice", "a@x.com", 1);

        SsoUserService.Resolved resolved = resolve("ext-1", "alice", null, false);

        assertNotNull(resolved);
        assertEquals(userId, resolved.userId());
        assertEquals(1, userCount(), "认领已有账号，不建新号");
        assertEquals(userId, linkedUserId("ext-1"), "认领后补写链接，避免下次重复认领");
    }

    @Test
    void claimsExistingUserByEmailWhenUsernameMisses() {
        long userId = insertUser("alice", "alice@x.com", 1);

        SsoUserService.Resolved resolved = resolve("ext-1", "unknown-name", "alice@x.com", false);

        assertNotNull(resolved);
        assertEquals(userId, resolved.userId());
        assertEquals(userId, linkedUserId("ext-1"));
    }

    // ── ③ 自动建号 ─────────────────────────────────────────────────────

    @Test
    void noMatchWithoutAutoCreateResolvesToNull() {
        assertNull(resolve("ext-1", "alice", "a@x.com", false));
        assertEquals(0, userCount(), "不允许建号就什么都不建");
        assertNull(linkedUserId("ext-1"), "也不留半条链接");
    }

    @Test
    void autoCreateBuildsEnabledUserWithRandomPasswordAndLink() {
        SsoUserService.Resolved resolved = resolve("ext-1", "alice", "a@x.com", true);

        assertNotNull(resolved);
        assertEquals("alice", resolved.username());
        assertTrue(resolved.userId() > 0);
        Map<String, Object> row = db.one("select password as p, enabled as e from sys_user where id = ?",
                List.of(resolved.userId()));
        assertEquals(1, ((Number) row.get("e")).intValue(), "新建账号默认启用");
        assertFalse(((String) row.get("p")).isEmpty(), "随机口令不为空（不给空口令登录）");
        assertEquals(resolved.userId(), linkedUserId("ext-1"));
        assertEquals(0, roleCount(resolved.userId()), "不给角色——授权由管理员事后加");
    }

    @Test
    void autoCreateIsIdempotentForTheSameExternalId() {
        long first = resolve("ext-1", "alice", null, true).userId();
        long second = resolve("ext-1", "alice", null, true).userId();

        assertEquals(first, second, "同一外部身份第二次走「已链接」分支，不重复建号");
        assertEquals(1, userCount());
    }

    // ── 用户名归一化 ───────────────────────────────────────────────────

    @Test
    void autoCreateStripsIllegalCharactersFromUsername() {
        SsoUserService.Resolved resolved = resolve("ext-1", "we!ir@d na$me", null, true);
        assertEquals("weirdname", resolved.username());
    }

    @Test
    void autoCreateFallsBackToEmailPrefixThenExternalId() {
        assertEquals("alice", resolve("ext-1", null, "alice@x.com", true).username(),
                "没给用户名就取邮箱前缀");

        String fromExternal = resolve("ext-2", null, null, true).username();
        assertTrue(fromExternal.startsWith("ext-2") || fromExternal.contains("ext"), "再退回外部 id：" + fromExternal);
    }

    @Test
    void autoCreateUsesPlaceholderWhenNothingUsable() {
        assertEquals("sso-user", resolve("ext-1", "!!!", null, true).username());
    }

    @Test
    void autoCreateTruncatesAndSuffixesToAvoidCollision() {
        String longName = "u".repeat(80);
        assertEquals(48, resolve("ext-1", longName, null, true).username().length(), "超长用户名截到 48");

        insertUser("alice", "a@x.com", 1);
        // 用户名带非法字符：② 步按**原样**用户名查不到 "alice"，③ 步归一成 "alice" 才发现撞名 → 加后缀
        assertEquals("alice-1", resolve("ext-2", "alice!", null, true).username(), "去非法字符后重名追加后缀");
    }

    // ── 二步验证 ───────────────────────────────────────────────────────

    @Test
    void totpEnabledReflectsTheRow() {
        long userId = insertUser("alice", "a@x.com", 1);

        assertFalse(SsoUserService.totpEnabled(ctx(), userId), "没记录即未开启");

        db.execute("insert into sys_user_totp (user_id, secret, enabled) values (?, ?, ?)",
                List.of(userId, "S3CR3T", 1));
        assertTrue(SsoUserService.totpEnabled(ctx(), userId), "开了二步验证就不能被 SSO 降级");

        db.execute("update sys_user_totp set enabled = 0 where user_id = ?", List.of(userId));
        assertFalse(SsoUserService.totpEnabled(ctx(), userId));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static SsoUserService.Resolved resolve(String externalId, String username, String email, boolean autoCreate) {
        return SsoUserService.resolve(ctx(), PROVIDER, externalId, username, email, autoCreate);
    }

    private static ScriptContext ctx() {
        return new ScriptContext(db);
    }

    private static long insertUser(String username, String email, int enabled) {
        return db.insert("insert into sys_user (username, password, nickname, email, enabled, create_time, update_time)"
                + " values (?, ?, ?, ?, ?, ?, ?)",
                List.of(username, "x", username, email, enabled, "2026-01-01 00:00:00", "2026-01-01 00:00:00"));
    }

    private static void link(long providerId, String externalId, long userId) {
        db.execute("insert into sys_user_identity (provider_id, external_id, user_id, create_time)"
                + " values (?, ?, ?, ?)", List.of(providerId, externalId, userId, "2026-01-01 00:00:00"));
    }

    private static Long linkedUserId(String externalId) {
        Map<String, Object> row = db.one(
                "select user_id as u from sys_user_identity where provider_id = ? and external_id = ?",
                List.of(PROVIDER, externalId));
        return row == null ? null : ((Number) row.get("u")).longValue();
    }

    private static int userCount() {
        return ((Number) db.one("select count(1) as c from sys_user").get("c")).intValue();
    }

    private static int roleCount(long userId) {
        return ((Number) db.one("select count(1) as c from sys_user_role where user_id = ?", List.of(userId))
                .get("c")).intValue();
    }
}
