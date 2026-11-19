package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link DataAccess} 的**事务语义与便利重载**（TD-1）：无参 `insert`、
 * **嵌套事务并入外层**（内层不独立提交、外层回滚连内层一起回）、
 * 事务体的**受检异常包成 IllegalStateException** / 运行时异常原样重抛、
 * 绑定连接上的运行时异常重抛。
 *
 * <p>真 SQLite（自己的库文件，`target/` 下随手可清）；建一张最小表自用，不碰内核表。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class DataAccessTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("data-access-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("da.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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

    @Test
    void insertWithoutParams() {
        long id = db.insert("insert into sys_user (username, password, nickname, enabled) "
                + "values ('da-user', 'x', 'DA', 1)");
        assertTrue(id > 0, "无参 insert 返回自增主键");
        assertNotNull(db.one("select id from sys_user where username = 'da-user'"));
    }

    @Test
    void nestedTxJoinsOuterAndRollsBackTogether() {
        // 建基线行（事务外），随后外层事务里：改基线 + 内层事务里插新行，外层抛错 ⇒ 全部回滚
        long base = db.insert("insert into sys_user (username, password, nickname, enabled) "
                + "values ('tx-base', 'x', 'B', 1)");
        IllegalStateException boom = assertThrows(IllegalStateException.class, () ->
                db.tx(() -> {
                    db.execute("update sys_user set nickname = 'changed' where id = ?", List.of(base));
                    // 嵌套 tx：不复开事务、直接并入外层（未覆盖分支）
                    Long inner = db.tx(() -> db.insert(
                            "insert into sys_user (username, password, nickname, enabled) "
                                    + "values ('tx-inner', 'x', 'I', 1)"));
                    assertTrue(inner > 0, "内层照常返回自增 id");
                    throw new IllegalStateException("rollback-please");
                }));
        assertEquals("rollback-please", boom.getMessage(), "运行时异常原样重抛");
        assertTrue(db.count("select count(*) as c from sys_user where username = 'tx-inner'") == 0,
                "内层插入随外层一起回滚（不独立提交）");
        Map<String, Object> baseRow = db.one("select nickname from sys_user where id = ?", List.of(base));
        assertEquals("B", baseRow.get("nickname"), "外层事务里的更新一并回滚");
    }

    @Test
    void checkedExceptionFromTxBodyWrappedAsIllegalState() {
        IllegalStateException wrapped = assertThrows(IllegalStateException.class, () ->
                db.tx(() -> { throw new IOException("boom-checked"); }));
        assertTrue(wrapped.getCause() instanceof IOException, "受检异常被包成 IllegalState，原因保留");
    }

    @Test
    void runtimeExceptionFromTxBodyRethrownAsIs() {
        IllegalArgumentException original = new IllegalArgumentException("boom-runtime");
        IllegalArgumentException rethrown = assertThrows(IllegalArgumentException.class,
                () -> db.tx(() -> { throw original; }));
        assertSame(original, rethrown, "运行时异常原样（同一实例）重抛");
    }

    @Test
    void runtimeErrorInsideBoundConnectionRethrown() {
        IllegalStateException boom = assertThrows(IllegalStateException.class, () ->
                db.tx(() -> {
                    // 事务绑定连接上执行坏 SQL ⇒ 运行时异常沿 onConnection 原样重抛（不吞不换形）
                    db.execute("delete from no_such_table_xyz");
                    return null;
                }));
        assertNotNull(boom.getMessage());
        // 事务已回滚：库里仍是干净状态（后续用例不受影响）
        assertTrue(db.count("select count(*) as c from sys_user where username = 'tx-inner'") == 0);
    }
}
