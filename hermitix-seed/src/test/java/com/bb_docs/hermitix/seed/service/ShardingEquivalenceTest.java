package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.Engine;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.Sharding;
import com.bb_docs.hermitix.seed.plugin.builtin.DecimalGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.EnumGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.RefGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 分片并行与串行的等价性（见 docs/11 §9）。 */
class ShardingEquivalenceTest {

    private static GeneratorRegistry generators() {
        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(new SeqGenerator());
        registry.register(new RefGenerator());
        registry.register(new DecimalGenerator());
        registry.register(new EnumGenerator());
        return registry;
    }

    private static EntityDef customer(long rows) {
        return new EntityDef("客户", rows, List.of(
                new FieldDef("custNo", "seq", Map.of("prefix", "C", "width", 6)),
                new FieldDef("等级", "enum", Map.of("values", List.of("金卡", "银卡", "普通")))),
                List.of());
    }

    private static EntityDef order(long rows) {
        return new EntityDef("订单", rows, List.of(
                new FieldDef("orderNo", "seq", Map.of("prefix", "OD", "width", 6)),
                new FieldDef("custNo", "ref",
                        Map.of("from", "客户", "field", "custNo", "by", "mod(1000)")),
                new FieldDef("amount", "decimal", Map.of("min", 1, "max", 9999, "scale", 2))),
                List.of());
    }

    @Test
    void shardedEqualsSerial() {
        EntityDef cust = customer(1000);
        EntityDef ord = order(500);
        List<EntityDef> entities = List.of(cust, ord);

        List<RowData> serial = new ArrayList<>();
        new Engine(generators(), Map.of(), 20261108L, entities, 100_000).generate(ord, serial::add);

        List<RowData> sharded = new ArrayList<>();
        new Engine(generators(), Map.of(), 20261108L, entities, 100_000)
                .generateSharded(ord, 8, sharded::add);

        assertEquals(500, serial.size());
        assertEquals(serial, sharded, "分片并行的结果必须与串行逐行一致");
    }

    @Test
    void splitCoversAllRowsContiguously() {
        List<long[]> ranges = Sharding.split(10, 3);
        assertEquals(3, ranges.size());
        assertEquals(0, ranges.get(0)[0]);
        assertEquals(10, ranges.get(ranges.size() - 1)[1]);
        long total = ranges.stream().mapToLong(r -> r[1] - r[0]).sum();
        assertEquals(10, total);
        for (int i = 1; i < ranges.size(); i++) {
            assertEquals(ranges.get(i - 1)[1], ranges.get(i)[0], "区间必须首尾相接");
        }
    }

    @Test
    void splitHandlesFewerRowsThanShards() {
        List<long[]> ranges = Sharding.split(2, 5);
        assertEquals(5, ranges.size());
        assertEquals(2, ranges.stream().mapToLong(r -> r[1] - r[0]).sum());
    }
}
