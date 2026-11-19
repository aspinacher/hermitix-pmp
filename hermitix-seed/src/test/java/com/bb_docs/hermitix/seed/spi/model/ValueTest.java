package com.bb_docs.hermitix.seed.spi.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValueTest {

    @Test
    void nilIsNull() {
        assertTrue(Value.nil().isNull(), "空值应 isNull()");
        assertNull(Value.nil().asText(), "空值的文本应为 null");
    }

    @Test
    void textValueKeepsTypeAndText() {
        Value v = Value.of("张三");
        assertEquals(FieldType.STRING, v.type());
        assertEquals("张三", v.asText(), "中文应原样呈现");
        assertFalse(v.isNull());
    }

    @Test
    void intValueTypeIsInt() {
        assertEquals(FieldType.INT, Value.ofInt(42).type());
    }

    /**
     * 日期值：逻辑类型 DATE，呈现文本按 format。
     *
     * <p>此前 DateGenerator 返回 {@code Value.of(格式化字符串)}，类型退化成 STRING，
     * 于是反推数据库日期列时自建的是 VARCHAR 列、JDBC 走 setString——
     * 到库里就不是日期了。类型必须保留，文本形态也不能变。
     */
    @Test
    void dateValueKeepsTypeAndFormattedText() {
        Value v = Value.ofDate(java.time.LocalDate.of(2026, 3, 5), "yyyy-MM-dd");
        assertEquals(FieldType.DATE, v.type(), "逻辑类型必须是 DATE，否则输出端建不出日期列");
        assertEquals("2026-03-05", v.asText(), "呈现文本仍按 format，文本输出端产物不变");
        assertFalse(v.isNull());
    }

    /** 默认形态（无 text）仍取 raw 的 toString。 */
    @Test
    void dateValueWithoutTextFallsBackToIso() {
        assertEquals("2026-03-05", Value.ofDate(java.time.LocalDate.of(2026, 3, 5)).asText());
    }

    /** 2 参数构造保持向后兼容（既有调用点不传 text）。 */
    @Test
    void twoArgConstructorLeavesTextNull() {
        Value v = new Value(FieldType.STRING, "abc");
        assertNull(v.text());
        assertEquals("abc", v.asText());
    }
}
