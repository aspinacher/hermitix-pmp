package com.bb_docs.hermitix.seed.kernel;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 行号区间切分：分片只是把 {@code [0, rows)} 切开，**不改动种子**（见 docs/11 §9）。
 *
 * <p>此类此前**零直接覆盖**，且它守护的正是「可分片」的根本前提：
 * {@code generateSharded} 与串行要逐字节一致，靠的就是「每行恰好被某一片覆盖一次」。
 * 一旦出现缝隙或重叠，症状是**数据静默丢失或重复**。
 */
class ShardingTest {

    /** 覆盖性断言：并集恰为 [0, rows)，且互不重叠。 */
    private static void assertExactCover(List<long[]> ranges, long rows) {
        long cursor = 0;
        for (long[] r : ranges) {
            assertEquals(cursor, r[0], "区间必须首尾相接，不能有缝隙也不能重叠");
            assertTrue(r[1] >= r[0], "区间末尾不得早于起点：" + r[0] + ".." + r[1]);
            cursor = r[1];
        }
        assertEquals(rows, cursor, "全区间的并集必须恰好是 [0, rows)");
    }

    @Test
    void evenSplit() {
        assertExactCover(Sharding.split(100, 4), 100);
        assertArrayEquals(new long[][] {{0, 25}, {25, 50}, {50, 75}, {75, 100}},
                Sharding.split(100, 4).toArray(new long[0][]));
    }

    /** 除不尽时余数分摊给前几片——前几片各多一行。 */
    @Test
    void remainderGoesToFirstShards() {
        List<long[]> ranges = Sharding.split(10, 3);
        assertExactCover(ranges, 10);
        assertEquals(4, ranges.get(0)[1] - ranges.get(0)[0]);
        assertEquals(3, ranges.get(1)[1] - ranges.get(1)[0]);
        assertEquals(3, ranges.get(2)[1] - ranges.get(2)[0]);
    }

    /** 片数多于行数：多出来的片是**空区间**，仍保持总数与顺序。 */
    @Test
    void moreShardsThanRowsYieldsEmptyRanges() {
        List<long[]> ranges = Sharding.split(2, 5);
        assertEquals(5, ranges.size(), "片数必须如数返回，空片也占位");
        assertExactCover(ranges, 2);
        assertEquals(2, ranges.stream().filter(r -> r[1] - r[0] > 0).count(),
                "只有前 2 片非空");
    }

    /** 边界：0 行、1 行、1 片、行数极大（接近 long 上限仍不溢出）。 */
    @Test
    void boundariesStayExact() {
        assertExactCover(Sharding.split(0, 4), 0);
        assertEquals(4, Sharding.split(0, 4).size());

        List<long[]> one = Sharding.split(1, 4);
        assertExactCover(one, 1);
        assertEquals(1, one.stream().filter(r -> r[1] - r[0] > 0).count());

        assertArrayEquals(new long[][] {{0, 1000}},
                Sharding.split(1000, 1).toArray(new long[0][]));

        // long 上限量级：base*shards 不溢出
        long huge = Long.MAX_VALUE - 3;
        assertExactCover(Sharding.split(huge, 7), huge);
    }

    /** 片数非正必须报错。 */
    @Test
    void rejectsNonPositiveShardCount() {
        assertThrows(IllegalArgumentException.class, () -> Sharding.split(100, 0));
        assertThrows(IllegalArgumentException.class, () -> Sharding.split(100, -3));
    }

    /**
     * 各片行数相差不超过 1——这是「均分」的量化含义。
     *
     * <p>若哪天实现退化成「最后一片吃掉全部余数」，这条会挂。
     */
    @Test
    void shardSizesDifferByAtMostOne() {
        for (long rows : new long[] {0, 1, 7, 100, 999, 123_457}) {
            for (int shards : new int[] {1, 2, 3, 8, 64}) {
                List<Long> sizes = new ArrayList<>();
                for (long[] r : Sharding.split(rows, shards)) {
                    sizes.add(r[1] - r[0]);
                }
                long min = sizes.stream().mapToLong(Long::longValue).min().orElse(0);
                long max = sizes.stream().mapToLong(Long::longValue).max().orElse(0);
                assertTrue(max - min <= 1,
                        "行数=" + rows + " 片数=" + shards + " 时片大小差应 ≤1，实际 [" + min + "," + max + "]");
            }
        }
    }
}
