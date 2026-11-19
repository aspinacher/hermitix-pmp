package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.DbDialect;
import com.bb_docs.hermitix.seed.spi.model.FieldType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 数据库方言：查找、标识符处理与清表语义。 */
class DialectsTest {

    @Test
    void findsByNameCaseInsensitivelyAndByUrl() {
        assertEquals("mysql", Dialects.byName("MySQL").name());
        assertEquals("dm", Dialects.byName("dm").name());
        assertEquals("ansi", Dialects.byName(null).name(), "未指定时用缺省方言");

        assertEquals("oracle", Dialects.fromUrl("jdbc:oracle:thin:@10.0.0.1:1521/XE").name());
        assertEquals("h2", Dialects.fromUrl("jdbc:h2:mem:x").name());
        assertEquals("postgresql", Dialects.fromUrl("jdbc:postgresql://localhost/db").name());
        assertEquals("ansi", Dialects.fromUrl("jdbc:未知:y").name(), "识别不出时回落缺省方言");

        assertTrue(Dialects.names().contains("dm"), () -> Dialects.names().toString());
        assertThrows(IllegalArgumentException.class, () -> Dialects.byName("不存在的库"));
    }

    @Test
    void oracleFoldsUnquotedIdentifiersToUpperCase() {
        DbDialect oracle = Dialects.byName("oracle");
        assertEquals("ORDER_NO", oracle.identifier("order_no"));
        assertEquals("ORDER_NO", oracle.identifier("Order_No"));
        assertEquals("\"MyCol\"", oracle.identifier("\"MyCol\""), "显式加双引号的应保持原样");
        assertEquals("`myCol`", oracle.identifier("`myCol`"), "反引号同理");

        assertEquals("TRUNCATE TABLE ORDER_INFO", oracle.truncateSql("ORDER_INFO"));
        assertFalse(oracle.supportsTruncateRollback(), "Oracle / 达梦 的 truncate 不可回滚");
    }

    @Test
    void mysqlKeepsIdentifiersAsIs() {
        DbDialect mysql = Dialects.byName("mysql");
        assertEquals("order_no", mysql.identifier("order_no"));
        assertEquals("com.mysql.cj.jdbc.Driver", mysql.driverClass());
        assertTrue(mysql.supportsTruncateRollback());
    }

    /** 标识符是拼进 SQL 文本的，非法字符必须在此拦成明确参数错误。 */
    @Test
    void rejectsIdentifiersThatCouldBreakSqlStructure() {
        DbDialect mysql = Dialects.byName("mysql");
        DbDialect oracle = Dialects.byName("oracle");

        assertThrows(IllegalArgumentException.class, () -> mysql.identifier("t; DROP TABLE x; --"));
        assertThrows(IllegalArgumentException.class, () -> mysql.identifier("has space"));
        assertThrows(IllegalArgumentException.class, () -> mysql.identifier("不带引号\""));

        assertThrows(IllegalArgumentException.class, () -> oracle.identifier("t; DROP TABLE x; --"));

        // 合法字符仍应通过：含 . # $ 的限定名
        assertEquals("MY_SCHEMA.ORDER_NO", oracle.identifier("MY_SCHEMA.ORDER_NO"));
        assertEquals("a#b", mysql.identifier("a#b"));
        assertEquals("a$b", mysql.identifier("a$b"));
    }

    /** 显式加引号的标识符是用户要求区分大小写，应原样保留；但引号必须成对。 */
    @Test
    void keepsExplicitlyQuotedIdentifiers() {
        assertEquals("\"MyCol\"", Dialects.byName("mysql").identifier("\"MyCol\""));
        assertEquals("`myCol`", Dialects.byName("mysql").identifier("`myCol`"));
        assertEquals("[My Col]", Dialects.byName("mysql").identifier("[My Col]"));

        assertThrows(IllegalArgumentException.class,
                () -> Dialects.byName("mysql").identifier("\"未闭合"));
    }

    /** 列类型映射：各库命名不同（Oracle/DM 用 VARCHAR2/NUMBER 且无原生 BOOLEAN）。 */
    @Test
    void mapsColumnTypesPerDialect() {
        DbDialect mysql = Dialects.byName("mysql");
        DbDialect oracle = Dialects.byName("oracle");
        DbDialect dm = Dialects.byName("dm");
        DbDialect pg = Dialects.byName("postgresql");

        assertEquals("BIGINT", mysql.columnType(FieldType.INT, null, null));
        assertEquals("VARCHAR(255)", mysql.columnType(FieldType.STRING, null, null));
        assertEquals("VARCHAR(64)", mysql.columnType(FieldType.STRING, 64, null));
        assertEquals("DECIMAL(12,2)", mysql.columnType(FieldType.DECIMAL, 12, 2));
        assertEquals("BOOLEAN", mysql.columnType(FieldType.BOOLEAN, null, null));

        // Oracle / 达梦：VARCHAR2、NUMBER、布尔用 NUMBER(1)，见 docs/16 §3
        assertEquals("VARCHAR2(255)", oracle.columnType(FieldType.STRING, null, null));
        assertEquals("NUMBER(19)", oracle.columnType(FieldType.INT, null, null));
        assertEquals("NUMBER(12,2)", oracle.columnType(FieldType.DECIMAL, 12, 2));
        assertEquals("NUMBER(1)", oracle.columnType(FieldType.BOOLEAN, null, null));
        assertEquals("VARCHAR2(255)", dm.columnType(FieldType.STRING, null, null),
                "达梦的类型命名与 Oracle 一致");

        assertEquals("BOOLEAN", pg.columnType(FieldType.BOOLEAN, null, null));

        // JSON 必须有归宿，不能让调用方拿到 null
        for (DbDialect d : List.of(mysql, oracle, dm, pg, Dialects.byName(null))) {
            assertNotNull(d.columnType(FieldType.JSON, null, null), d.name() + " 应支持 JSON 列");
        }
    }
}
