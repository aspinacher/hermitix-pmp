package com.bb_docs.hermitix.seed.kernel;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class SeedDerivationTest {

    private static List<Long> take(DefaultRng rng, int n) {
        return LongStream.range(0, n).map(i -> rng.nextLong()).boxed().toList();
    }

    @Test
    void sameCoordinatesProduceSameStream() {
        assertEquals(
                take(DefaultRng.of(1L, "订单", "金额", 42, "value"), 8),
                take(DefaultRng.of(1L, "订单", "金额", 42, "value"), 8),
                "同一坐标必须产生完全相同的流（可复现）");
    }

    @Test
    void differentRunSeedDiffers() {
        assertNotEquals(
                take(DefaultRng.of(1L, "订单", "金额", 0, "value"), 4),
                take(DefaultRng.of(2L, "订单", "金额", 0, "value"), 4));
    }

    @Test
    void differentFieldDiffers() {
        assertNotEquals(
                take(DefaultRng.of(1L, "订单", "金额", 0, "value"), 4),
                take(DefaultRng.of(1L, "订单", "数量", 0, "value"), 4));
    }

    @Test
    void differentRowDiffers() {
        assertNotEquals(
                take(DefaultRng.of(1L, "订单", "金额", 0, "value"), 4),
                take(DefaultRng.of(1L, "订单", "金额", 1, "value"), 4));
    }

    @Test
    void differentPurposeDiffers() {
        assertNotEquals(
                take(DefaultRng.of(1L, "订单", "金额", 0, "value"), 4),
                take(DefaultRng.of(1L, "订单", "金额", 0, "reroll#1"), 4),
                "重掷流必须与首取值不同");
    }

    @Test
    void streamsAreIndependent() {
        List<Long> expected = take(DefaultRng.of(7L, "订单", "金额", 5, "value"), 5);
        take(DefaultRng.of(7L, "订单", "数量", 5, "value"), 100);
        assertEquals(expected, take(DefaultRng.of(7L, "订单", "金额", 5, "value"), 5),
                "消费其它字段的流不得影响本字段的流（无共享可变状态）");
    }
}
