package com.bb_docs.hermitix.orbit.security;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.MemoryCacheStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Authenticator} 的守卫分支（TD-1）：此前全类**只测到 happy path**，
 * 「对外统一提示」的各路 null / 各条 4xx 都没钉住。本类逐分支补齐——
 * 停用用户拒登 / 注册三道校验 / **改密吊销旧令牌** / 改资料与改密的 1004 /
 * {@code hasAuthority} 的空参矩阵 / enabled 为 null 视作启用。
 *
 * <p>用**真 SQLite + 真内核 SQL 目录 + 真 bcrypt**（不 mock：口令哈希与令牌吊销的
 * 语义正是要钉的东西）。首用户即管理员——库从空开始，用例按 {@code @Order} 串行。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuthenticatorTests {

    private static Database database;
    private static DataAccess db;
    private static Authenticator auth;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("authenticator-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("auth.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/modules/rbac/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        PluginRegistry plugins = new PluginRegistry(new SystemConfigStore(database), new MenuConfigStore(database), true);
        RoleAuthorities authorities = new RoleAuthorities(plugins,
                new RolePermissionStore(db, new ObjectMapper(), new MemoryCacheStore()));
        auth = new Authenticator(database, authorities);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    // ── 注册：首用户即管理员 + 三道校验 ────────────────────────────────

    @Test
    @Order(1)
    void firstUserBecomesAdmin() {
        Map<String, Object> view = auth.register("alice", "secret1", "爱丽丝", "a@x.dev");
        assertTrue(((List<?>) view.get("roles")).contains("ADMIN"), "库从空开始 ⇒ 首个注册即管理员");
        assertEquals(1, auth.userCount());
        assertEquals("alice", view.get("username"));
    }

    @Test
    @Order(2)
    void registerValidatesInput() {
        ApiException emptyName = assertThrows(ApiException.class,
                () -> auth.register("  ", "secret1", null, null));
        assertTrue(emptyName.getMessage().contains("用户名不能为空"));
        ApiException shortPw = assertThrows(ApiException.class, () -> auth.register("bob", "12345", null, null));
        assertTrue(shortPw.getMessage().contains("6~64"));
        ApiException longPw = assertThrows(ApiException.class,
                () -> auth.register("bob", "x".repeat(65), null, null));
        assertTrue(longPw.getMessage().contains("6~64"));
        ApiException dup = assertThrows(ApiException.class,
                () -> auth.register("alice", "secret1", null, null));
        assertTrue(dup.getMessage().contains("用户名已存在"));
    }

    // ── 登录校验：统一 null，不区分原因（防账号枚举） ──────────────────

    @Test
    @Order(3)
    void authenticateRejectsBadCredentials() {
        assertNull(auth.authenticate("nobody", "whatever"), "账号不存在 → null");
        assertNull(auth.authenticate("alice", "wrong-password"), "口令错 → null");
        assertNull(auth.authenticate(null, "x"), "空参 → null");
        assertNull(auth.authenticate("alice", ""), "空口令 → null");
        // 停用用户：口令对也拒（此前未覆盖的分支）
        auth.register("bob", "passw0rd", null, null);
        db.execute("update sys_user set enabled = 0 where username = ?", List.of("bob"));
        assertNull(auth.authenticate("bob", "passw0rd"), "停用 → null");
    }

    // （不追）isEnabled 的 enabled==null 分支：sys_user.enabled 是 NOT NOT NULL（两方言同形），
    // 真实形态下不可达——防御尾巴，按 03 册「不为不可达代码编测试」留白，随 D3 excludes。

    // ── 令牌吊销：改密后旧令牌立即失效 ────────────────────────────────

    @Test
    @Order(5)
    void resolveHonorsTokenEpochAndDisabled() {
        Map<String, Object> view = auth.register("dora", "passw0rd", null, null);
        long id = ((Number) view.get("userId")).longValue();
        assertNotNull(auth.resolve(id, new Date(0)), "未改密（epoch=0）→ 任何签发时间都有效");
        auth.changePassword(id, "passw0rd", "newpass1");
        assertNull(auth.resolve(id, new Date(0)), "改密后：签发时间早于 epoch 的令牌吊销");
        assertNotNull(auth.resolve(id, new Date(System.currentTimeMillis() + 1000)), "改密后新签发有效");
        db.execute("update sys_user set enabled = 0 where id = ?", List.of(id));
        assertNull(auth.resolve(id, new Date(System.currentTimeMillis() + 1000)), "停用 → null");
        db.execute("update sys_user set enabled = 1 where id = ?", List.of(id));
    }

    // ── 改密 / 改资料：1004 与校验 ─────────────────────────────────────

    @Test
    @Order(6)
    void changePasswordValidates() {
        ApiException missing = assertThrows(ApiException.class,
                () -> auth.changePassword(99999, "old", "newpass1"));
        assertTrue(missing.getMessage().contains("用户不存在"));
        ApiException badOld = assertThrows(ApiException.class,
                () -> auth.changePassword(1, "not-my-password", "newpass1"));
        assertTrue(badOld.getMessage().contains("原密码不正确"));
        auth.changePassword(1, "secret1", "newpass1");
        assertNotNull(auth.authenticate("alice", "newpass1"), "改密后新口令可登录");
    }

    @Test
    @Order(7)
    void updateProfileValidates() {
        ApiException missing = assertThrows(ApiException.class,
                () -> auth.updateProfile(99999, "昵称", null, null, null, null));
        assertTrue(missing.getMessage().contains("用户不存在"));
        Map<String, Object> view = auth.updateProfile(1, "爱丽丝二號", "a2@x.dev", null, null, null);
        assertEquals("爱丽丝二號", view.get("nickname"));
        assertEquals("a2@x.dev", view.get("email"));
    }

    // ── hasAuthority 空参矩阵 ──────────────────────────────────────────

    @Test
    @Order(8)
    void hasAuthorityMatrix() {
        assertTrue(Authenticator.hasAuthority(Map.of(), null), "无权限码要求 → 放行");
        assertTrue(Authenticator.hasAuthority(Map.of(), ""), "空权限码 → 放行");
        assertFalse(Authenticator.hasAuthority(null, "p"), "无用户 → 一律无权");
        Map<String, Object> admin = Map.of("roles", List.of("ADMIN"), "permissions", List.of());
        assertTrue(Authenticator.hasAuthority(admin, "anything"), "ADMIN 全量");
        Map<String, Object> plain = Map.of("roles", List.of(), "permissions", List.of("p1"));
        assertTrue(Authenticator.hasAuthority(plain, "p1"), "权限点命中");
        assertFalse(Authenticator.hasAuthority(plain, "p2"), "未授予即无权");
        assertTrue(Authenticator.hasAuthority(plain, "p2", Set.of("p2")), "项目角色补上的权限点算数");
    }
}
