package com.bb_docs.hermitix.mock.server.kafka;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 消费组偏移量存储（M03b）：group → topic-partition → committed offset。
 *
 * <p>简化模型（诚实记录）：**单进程内存态**（重启即空）；挡板单节点无 rebalance 状态机——
 * 消费组协调走「首成员即 leader、单成员直接 assign 全部订阅分区」的最小满足
 * （真 Kafka 的选举/再平衡协议不在挡板定位内，见分册 K-7）。
 */
public final class KafkaOffsetStore {

    /** group → (topic + "/" + partition → committed offset)。 */
    private final Map<String, Map<String, Long>> committed = new ConcurrentHashMap<>();

    public void commit(String group, String topic, int partition, long offset) {
        committed.computeIfAbsent(group, g -> new ConcurrentHashMap<>())
                 .put(topic + "/" + partition, offset);
    }

    public long fetch(String group, String topic, int partition) {
        Map<String, Long> m = committed.get(group);
        if (m == null) {
            return -1;   // 未提交过 = 无效偏移（客户端据此从头消费）
        }
        Long v = m.get(topic + "/" + partition);
        return v != null ? v : -1;
    }

    /** 清空某组（LeaveGroup / 组重建测试用）。 */
    public void clearGroup(String group) {
        committed.remove(group);
    }
}