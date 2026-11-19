package com.bb_docs.hermitix.orbit.config;

import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SchemaInitializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 敏感配置键的形状自检（S-170）：写 `sys_config` 时挡掉「把平台登录账号填进外部系统凭据键」。
 *
 * <p>对应事故：2026-11-01 `storage.s3.accessKey` 等 5 对键被写成 `admin` / `Admin@123456`，
 * 覆盖层只管「非空就生效」→ 存储 / 邮件 / 样本汇三域静默全坏、启动不报错。</p>
 */
class SensitiveConfigGuardTests {

    @TempDir
    Path dir;

    private Database database;

    @BeforeEach
    void setUp() {
        SqlCatalog.clear();
        com.bb_docs.hermitix.orbit.config.PlatformConfig config = new com.bb_docs.hermitix.orbit.config.PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + dir.resolve("guard.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        config.pluginEnabled = false;
        database = new Database(config);
        SchemaInitializer.initialize(database, config);
    }

    @AfterEach
    void tearDown() {
        if (database != null) {
            database.close();
        }
        SqlCatalog.clear();
    }

    /** 事故原样：把内置管理员**名**填进凭据键 → 拒写。 */
    @Test
    void builtinAdminNameRejected() {
        assertTrue(rejected("storage.s3.accessKey", "admin"));
        assertTrue(rejected("notify.smtp.username", "ADMIN"));
    }

    /**
     * 口令值本身**不拦**：`Admin@123456` 是 `admin` 账号的**口令**，不是登录名——
     * 而平台口令在库里是 bcrypt 散列，本类拿不到明文，无法（也不该）逐条比对。
     * **真实防线在别处**：口令这类值应走 `env:` 引用（见 {@link #envReferencePasses}），
     * 明文不进库就从根上没有「填错」这回事。
     */
    @Test
    void passwordValueIsNotALoginNameSoItPasses() {
        assertFalse(rejected("notify.smtp.password", "Admin@123456"));
    }

    /** 库里真实存在的登录名同样拒写——凭据与平台账号是两套东西。 */
    @Test
    void existingLoginNameRejected() {
        insertUser("board-viewer");
        assertTrue(rejected("perf.sink.username", "board-viewer"));
    }

    /** 大小写不敏感：`ADMIN` / `Board-Viewer` 都算撞名。 */
    @Test
    void comparisonIsCaseInsensitive() {
        insertUser("board-viewer");
        assertTrue(rejected("storage.s3.secretKey", "ADMIN"));
        assertTrue(rejected("storage.s3.secretKey", "Board-Viewer"));
    }

    /** 正常的外部凭据放行（不误伤）。 */
    @Test
    void realExternalCredentialPasses() {
        assertFalse(rejected("storage.s3.accessKey", "AKIAIOSFODNN7EXAMPLE"));
        assertFalse(rejected("perf.sink.secret", "influx-token-9f8e7d"));
    }

    /** `env:` 指针形态放行（TD-4 口令外置，明文不进库，没有写错的可能）。 */
    @Test
    void envReferencePasses() {
        assertFalse(rejected("perf.sink.secret", "env:PERF_SINK_SECRET"));
        assertFalse(rejected("notify.smtp.password", "env:SMTP_PASSWORD"));
    }

    /** 空串 = 清除该项（让环境变量 / 默认重新生效）——合法操作，不拦。 */
    @Test
    void blankClearsTheKey() {
        assertFalse(rejected("storage.s3.accessKey", ""));
        assertFalse(rejected("storage.s3.accessKey", "   "));
        assertFalse(rejected("storage.s3.accessKey", null));
    }

    /** 非敏感键一律不碰（不管值是什么）。 */
    @Test
    void unrelatedKeysUntouched() {
        assertFalse(rejected("storage.s3.endpoint", "admin"));
        assertFalse(rejected("locale.language", "admin"));
    }

    /** 不带库也能判内置管理员名（`database == null` 路径）。 */
    @Test
    void worksWithoutDatabase() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("notify.smtp.username", "admin");
        assertTrue(SensitiveConfigGuard.check(values, (Database) null).size() == 1);
    }

    private void insertUser(String username) {
        // kernel.user.insert 已随用户域收编删除（B4a）：播种改原生 SQL，同库同语义
        database.execute("insert into sys_user (username, password, nickname, email, enabled, create_time, update_time) " +
                "values (?, ?, ?, ?, 1, ?, ?)",
                java.util.Arrays.asList(username, "x", username, username + "@x", "2026-11-02", "2026-11-02"));
    }

    private boolean rejected(String key, String value) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put(key, value);
        return !SensitiveConfigGuard.check(values, database).isEmpty();
    }
}
