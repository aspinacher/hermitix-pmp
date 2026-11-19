package com.bb_docs.hermitix.seed.kernel;

import java.util.ArrayList;
import java.util.List;

/** 行号区间切分（见 docs/11 §9）：分片只是把 [0, rows) 切开，**不改动种子**。 */
public final class Sharding {

    private Sharding() {
    }

    /** 把 {@code [0, rows)} 尽量均分为 {@code shards} 个区间，返回 {@code {start, end}} 列表。 */
    public static List<long[]> split(long rows, int shards) {
        if (shards <= 0) {
            throw new IllegalArgumentException("分片数必须为正：" + shards);
        }
        List<long[]> ranges = new ArrayList<>(shards);
        long base = rows / shards;
        long remainder = rows % shards;
        long start = 0;
        for (int i = 0; i < shards; i++) {
            long length = base + (i < remainder ? 1 : 0);
            ranges.add(new long[] {start, start + length});
            start += length;
        }
        return ranges;
    }
}
