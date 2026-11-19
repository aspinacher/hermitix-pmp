package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.Engine;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.plugin.builtin.RefGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 端到端：行号关联（ref + 映射函数 + 取值池）。 */
class RefEndToEndTest {

    private static GeneratorRegistry registry() {
        GeneratorRegistry r = new GeneratorRegistry();
        r.register(new SeqGenerator());
        r.register(new RefGenerator());
        return r;
    }

    private static EntityDef customer(long rows) {
        return new EntityDef("客户", rows, List.of(
                new FieldDef("custNo", "seq", Map.of("prefix", "C", "width", 6))), List.of());
    }

    private static EntityDef order(long rows, String by) {
        return new EntityDef("订单", rows, List.of(
                new FieldDef("orderNo", "seq", Map.of("prefix", "OD", "width", 6)),
                new FieldDef("custId", "ref", Map.of("from", "客户", "field", "custNo", "by", by))),
                List.of());
    }

    private static Engine engine(EntityDef cust, EntityDef ord) {
        return new Engine(registry(), Map.of(), 20261108L, List.of(cust, ord), 100_000);
    }

    @Test
    void moduloMappingReusesCustomers() {
        EntityDef cust = customer(1000);
        EntityDef ord = order(120, "mod(1000)");
        Engine e = engine(cust, ord);

        assertEquals("C000001", e.evalRow(ord, 0, 0).value("custId").asText());
        RowData r105 = e.evalRow(ord, 105, 105);
        assertEquals("OD000106", r105.value("orderNo").asText());
        assertEquals("C000106", r105.value("custId").asText());
    }

    @Test
    void divMappingGroupsOrdersPerCustomer() {
        EntityDef cust = customer(10);
        EntityDef ord = order(30, "div(3)");
        Engine e = engine(cust, ord);

        assertEquals("C000001", e.evalRow(ord, 2, 2).value("custId").asText());
        assertEquals("C000002", e.evalRow(ord, 3, 3).value("custId").asText());
        assertEquals("C000002", e.evalRow(ord, 5, 5).value("custId").asText());
        assertEquals("C000003", e.evalRow(ord, 6, 6).value("custId").asText());
    }

    @Test
    void refValueEqualsSourceEntityRow() {
        EntityDef cust = customer(1000);
        EntityDef ord = order(1200, "mod(1000)");
        Engine e = engine(cust, ord);

        String direct = e.evalRow(cust, 42, 42).value("custNo").asText();
        String viaRef = e.evalRow(ord, 1042, 1042).value("custId").asText();
        assertEquals(direct, viaRef, "引用值应与源实体该行完全一致");
    }

    @Test
    void undeclaredEntityFails() {
        EntityDef ord = order(1, "oneToOne");
        Engine e = new Engine(registry(), Map.of(), 1L);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> e.evalRow(ord, 0, 0));
        assertTrue(ex.getMessage().contains("未声明的实体"), ex.getMessage());
    }

    @Test
    void outOfRangeRefFails() {
        EntityDef cust = customer(5);
        EntityDef ord = order(10, "mod(10)");
        Engine e = engine(cust, ord);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> e.evalRow(ord, 5, 5));
        assertTrue(ex.getMessage().contains("关联越界"), ex.getMessage());
    }
}
