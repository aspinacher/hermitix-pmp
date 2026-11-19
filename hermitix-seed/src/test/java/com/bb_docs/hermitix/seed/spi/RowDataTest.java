package com.bb_docs.hermitix.seed.spi;

import com.bb_docs.hermitix.seed.spi.model.FieldType;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RowDataTest {

    @Test
    void lookupByFieldName() {
        RowData row = new RowData("订单", 3, 3, List.of(
                new RowData.NamedValue("orderNo", Value.of("OD0001")),
                new RowData.NamedValue("amount", Value.ofInt(100))));

        assertEquals("OD0001", row.value("orderNo").asText());
        assertEquals(FieldType.INT, row.value("amount").type());
        assertEquals(3, row.rowIndex());
    }

    @Test
    void missingFieldReturnsNull() {
        RowData row = new RowData("订单", 0, 0, List.of());
        assertNull(row.value("不存在"));
    }
}
