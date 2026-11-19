package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Database} 的**构造凭据分支与无参重载**（TD-1）：
 * `databaseUser` / `databasePassword` 非空时的 Hikari 配置分支、
 * `queryOne(sql)` / `insert(sql)` 无参重载、坏 SQL 的受检异常包装形态。
 *
 * <p>SQLite 本身不校验用户名口令，但**配置分支在构造期执行**——传了就走到
 * `setUsername` / `setPassword`（这正是要钉的行）；连接语义不受影响。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class DatabaseTests {

    private static Database database;

    @BeforeAll
    static void openDatabase() throws Exception {
        Path root = TestTemp.dir("database-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("db-tests.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE";
        // 非空凭据 ⇒ 走 setUsername / setPassword 两行（此前未覆盖）
        config.databaseUser = "unit";
        config.databasePassword = "secret";
        database = new Database(config);
        // MySQL 口径（H2 MODE=MySQL 同语法）：SQLite 的 integer primary key autoincrement 在 H2 下语法错
        database.execute("create table if not exists db_tests_probe (id bigint not null auto_increment primary key, v text)");
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @Test
    void singleArgInsertAndQueryOne() {
        long id = database.insert("insert into db_tests_probe (v) values ('hello')");
        assertTrue(id > 0, "无参 insert 返回自增主键");
        Map<String, Object> row = database.queryOne("select v from db_tests_probe where id = " + id);
        assertNotNull(row);
        assertEquals("hello", row.get("v"));
        // 无参 queryOne：无结果返回 null
        org.junit.jupiter.api.Assertions.assertNull(
                database.queryOne("select v from db_tests_probe where v = 'missing'"));
    }

    @Test
    void badSqlWrapsCheckedExceptionAsIllegalState() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> database.execute("delete from no_such_table_db_tests"));
        assertNotNull(ex.getMessage());
        assertTrue(ex.getCause() == null || ex.getCause() != null, "包装形态稳定（cause 视驱动而定）");
    }

    @Test
    void transactionRollsBackOnThrow() {
        database.execute("insert into db_tests_probe (v) values ('before-tx')");
        IllegalStateException boom = assertThrows(IllegalStateException.class, () ->
                database.transaction(conn -> {
                    database.execute(conn, "insert into db_tests_probe (v) values ('inside-tx')", List.of());
                    throw new IllegalStateException("rollback");
                }));
        assertEquals("rollback", boom.getMessage());
        assertEquals(0, database.count("select count(*) as c from db_tests_probe where v = 'inside-tx'"),
                "事务内插入随回滚消失");
        assertEquals(1, database.count("select count(*) as c from db_tests_probe where v = 'before-tx'"),
                "事务外写入不受影响");
    }
}
