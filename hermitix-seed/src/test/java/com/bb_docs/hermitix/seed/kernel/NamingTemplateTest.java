package com.bb_docs.hermitix.seed.kernel;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NamingTemplateTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 8, 14, 30, 5);

    private static NamingVars vars() {
        return new NamingVars("对账", "订单", "20261108-143005-abcd", "B20261108143005",
                NOW, 7, Map.of("机构号", "0012"));
    }

    @Test
    void entityAndScript() {
        assertEquals("订单-对账", NamingTemplate.render("{entity}-{script}", vars()));
    }

    @Test
    void dateTimeFormats() {
        assertEquals("20261108", NamingTemplate.render("{date:yyyyMMdd}", vars()));
        assertEquals("2026-11-08", NamingTemplate.render("{date}", vars()));
        assertEquals("143005", NamingTemplate.render("{time:HHmmss}", vars()));
    }

    @Test
    void seqWithPadding() {
        assertEquals("7", NamingTemplate.render("{seq}", vars()));
        assertEquals("0007", NamingTemplate.render("{seq:4}", vars()));
    }

    @Test
    void paramLookup() {
        assertEquals("0012", NamingTemplate.render("{param:机构号}", vars()));
    }

    @Test
    void fullPattern() {
        assertEquals("订单_0012_20261108_0007.txt",
                NamingTemplate.render("{entity}_{param:机构号}_{date:yyyyMMdd}_{seq:4}.txt", vars()));
    }

    @Test
    void unknownParamFails() {
        assertThrows(IllegalArgumentException.class,
                () -> NamingTemplate.render("{param:不存在}", vars()));
    }

    @Test
    void unknownTokenFails() {
        assertThrows(IllegalArgumentException.class,
                () -> NamingTemplate.render("x_{不存在}", vars()));
    }
}
