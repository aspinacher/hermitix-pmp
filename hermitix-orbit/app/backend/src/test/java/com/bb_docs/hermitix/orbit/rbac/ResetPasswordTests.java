package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ResetPassword}（管理员重置用户密码）主体此前**整块未覆盖**（TD-1）：
 * 本类钉住——用户不存在 1004 / 密码缺·短·长 各 1001 / 成功后 **bcrypt 落库 +
 * token_epoch 推到当前毫秒**（该用户旧令牌全部吊销的机制所在）。
 *
 * <p>用**真 SQLite + 真 rbac SQL 目录 + 真内核 sys_user 表**（重置写的就是内核的表，
 * 故两份 schema 都要装；目录按源分别守卫，防「key 重复」的顺序依赖——OpsPoolP5Tests 同款教训）。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class ResetPasswordTests {

    private static Database database;
    private static DataAccess db;
    private final ResetPassword handler = new ResetPassword();

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("rbac.user.existsById")) {
            SqlCatalog.loadText("rbac", Files.readString(
                    Path.of("app/backend/src/main/resources/modules/rbac/sql/rbac.sql"), StandardCharsets.UTF_8));
        }
        assertTrue(SqlCatalog.keys().contains("rbac.user.existsById"), "rbac 目录应含 rbac.user.existsById");
        assertTrue(SqlCatalog.keys().contains("rbac.resetPassword.update"), "rbac 目录应含 rbac.resetPassword.update");
        Path root = TestTemp.dir("reset-password-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("reset.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/modules/rbac/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshUsers() {
        db.execute("delete from sys_user");
        db.execute("insert into sys_user (username, password, nickname, enabled, create_time, update_time) "
                + "values ('carol', 'old-hash', 'C', 1, '2026-11-12 00:00:00', '2026-11-12 00:00:00')");
    }

    private ScriptContext context(long id, String password) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(id));
        request.body = new LinkedHashMap<>();
        if (password != null) {
            request.body.put("password", password);
        }
        ctx.request = request;
        return ctx;
    }

    private long idOf(String username) {
        return ((Number) db.one("select id from sys_user where username = ?", List.of(username)).get("id")).longValue();
    }

    @Test
    void missingUserReportsNotFound() {
        assertEquals(1004, code(handler.handle(context(99999, "newpass1"))), "用户不存在");
    }

    @Test
    void passwordLengthValidated() {
        assertEquals(1001, code(handler.handle(context(idOf("carol"), null))), "缺密码 → 1001");
        assertEquals(1001, code(handler.handle(context(idOf("carol"), "12345"))), "过短 → 1001");
        assertEquals(1001, code(handler.handle(context(idOf("carol"), "x".repeat(65)))), "过长 → 1001");
    }

    @Test
    void resetHashesAndRevokesOldTokens() {
        long id = idOf("carol");
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) ((Map<?, ?>) handler.handle(context(id, "newpass1"))).get("data");
        assertEquals(true, data.get("reset"));
        assertEquals(id, ((Number) data.get("id")).longValue());
        Map<String, Object> row = db.one("select password, token_epoch from sys_user where id = ?", List.of(id));
        assertTrue(String.valueOf(row.get("password")).startsWith("$2"), "bcrypt 哈希落库，不再存原文");
        assertTrue(((Number) row.get("token_epoch")).longValue() > 0, "token_epoch 被推到当前毫秒 ⇒ 旧令牌吊销");
    }

    private static int code(Object envelope) {
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }
}
