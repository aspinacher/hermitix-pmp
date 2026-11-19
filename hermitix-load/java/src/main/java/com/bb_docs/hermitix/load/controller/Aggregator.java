package com.bb_docs.hermitix.load.controller;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 指标汇聚器：多代理的 1 秒桶按 ScenarioID 归并。
 *
 * <p><b>分位数在合并后的样本全集上算，不对各代理的分位数求平均</b>——
 * 后者误差不可控（docs/05；Go 的 aggregator 同一条）。桶的合并语义
 * 用引擎自己的 {@code Bucket.mergeFrom}（计数累加、samples 合并池）。
 *
 * <p>数据缺口声明（dropped/ringWrapped）按代理**累加**——每个代理
 * 丢的都是独立的数据。
 */
public final class Aggregator {

    /** scenarioId → 合并桶。 */
    private final Map<String, com.bb_docs.hermitix.load.metrics.Bucket> byScenario =
            new ConcurrentHashMap<>();

    /** scenarioId → 各代理的缺口声明。 */
    private final Map<String, Map<String, int[]>> gaps = new ConcurrentHashMap<>();

    /** scenarioId → 首批到达时刻(算 elapsed 用)。 */
    private final Map<String, Long> startedAt = new ConcurrentHashMap<>();

    /** 汇入一批指标。 */
    public void merge(String agentId, String scenarioId,
                      List<com.bb_docs.hermitix.load.metrics.Bucket> buckets,
                      int dropped, int ringWrapped) {
        if (scenarioId == null || scenarioId.isEmpty()) {
            return;
        }
        startedAt.putIfAbsent(scenarioId, System.currentTimeMillis());
        com.bb_docs.hermitix.load.metrics.Bucket total =
                byScenario.computeIfAbsent(scenarioId,
                        k -> new com.bb_docs.hermitix.load.metrics.Bucket());
        for (com.bb_docs.hermitix.load.metrics.Bucket b : buckets) {
            total.mergeFrom(b);
        }
        if (dropped > 0 || ringWrapped > 0) {
            gaps.computeIfAbsent(scenarioId, k -> new LinkedHashMap<>())
                    .put(agentId, new int[]{dropped, ringWrapped});
        }
    }

    /** 当前合并快照（报表数据源）。 */
    public com.bb_docs.hermitix.load.metrics.Bucket snapshot(String scenarioId) {
        return byScenario.get(scenarioId);
    }

    /** 该场景的起始时刻（elapsed 计算；未见过返回 null）。 */
    public Long startedAt(String scenarioId) {
        return startedAt.get(scenarioId);
    }

    /** 该场景的缺口声明（代理 → [dropped, ringWrapped]）。 */
    public Map<String, int[]> gaps(String scenarioId) {
        return gaps.getOrDefault(scenarioId, Map.of());
    }

    /** 有数据的场景列表。 */
    public List<String> scenarios() {
        return byScenario.keySet().stream().sorted().toList();
    }
}