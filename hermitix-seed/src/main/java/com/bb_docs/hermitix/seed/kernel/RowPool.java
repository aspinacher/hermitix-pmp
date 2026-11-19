package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongFunction;

/**
 * 取值池：按 (实体, 行号) 缓存已生成的行，供跨实体关联按行号取值（见 docs/11 §5）。
 *
 * <p>由于每行的值只由 (种子, 实体, 行号) 决定，「未命中重算」与「首次生成」结果一致，
 * 池只是加速器；容量满时按 LRU 淘汰。
 */
public final class RowPool {

    private final int capacityPerEntity;
    private final Map<String, LinkedHashMap<Long, RowData>> cache = new HashMap<>();

    private long hits;
    private long misses;

    public RowPool(int capacityPerEntity) {
        this.capacityPerEntity = Math.max(1, capacityPerEntity);
    }

    /** 取实体某行；未命中则用 loader 生成并缓存。线程安全（分片并行共用同一池）。 */
    public synchronized RowData get(EntityDef entity, long rowIndex, LongFunction<RowData> loader) {
        LinkedHashMap<Long, RowData> byRow = cache.computeIfAbsent(
                entity.name(), k -> new LinkedHashMap<>(16, 0.75f, true));
        RowData cached = byRow.get(rowIndex);   // 访问序自动刷新 LRU
        if (cached != null) {
            hits++;
            return cached;
        }
        misses++;
        RowData row = loader.apply(rowIndex);
        byRow.put(rowIndex, row);
        if (byRow.size() > capacityPerEntity) {
            var it = byRow.entrySet().iterator();
            it.next();
            it.remove();
        }
        return row;
    }

    /** 当前缓存的行数（用于测试与诊断）。 */
    public synchronized int size() {
        return cache.values().stream().mapToInt(Map::size).sum();
    }

    /** 命中次数（省下一次重新求值）。 */
    public synchronized long hits() {
        return hits;
    }

    /** 未命中次数（每次都真的算了一遍）。 */
    public synchronized long misses() {
        return misses;
    }

    /** 未命中率 0..1；一次都没取过时返回 0，避免除零。 */
    public synchronized double missRate() {
        long total = hits + misses;
        return total == 0 ? 0.0 : (double) misses / total;
    }
}
