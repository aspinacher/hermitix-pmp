package com.bb_docs.hermitix.mock.server.kafka;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 消费组协调态（M03d）：group → generation / member / 成员表。
 *
 * <p>最小满足（诚实记录，K-7 同源）：单节点**无 rebalance 状态机**——JoinGroup 首成员
 * 直接当 leader、generation=1；SyncGroup 把「该成员请求带上来的分区」原样回 assign；
 * Heartbeat 不校验（恒 REBALANCE_IN_PROGRESS 之外的 0）。多成员/再平衡/静态成员留 M03e。
 */
public final class KafkaGroupStore {

    private final Map<String, Long> generations = new ConcurrentHashMap<>();
    private final Map<String, String> leaders = new ConcurrentHashMap<>();
    private final Map<String, java.util.Set<String>> members = new ConcurrentHashMap<>();

    /** JoinGroup：登记成员并返回世代号（单成员即 leader）。 */
    public long join(String group, String memberId) {
        long gen = generations.merge(group, 1L, (a, b) -> a + 1);
        leaders.putIfAbsent(group, memberId);
        members.computeIfAbsent(group, g -> java.util.concurrent.ConcurrentHashMap.newKeySet()).add(memberId);
        return gen;
    }

    public String leader(String group) {
        return leaders.get(group);
    }

    public java.util.Set<String> members(String group) {
        var s = members.get(group);
        return s != null ? s : java.util.Set.of();
    }

    /** LeaveGroup：摘除成员；最后一名离开即清空组（偏移保留）。 */
    public void leave(String group, String memberId) {
        var s = members.get(group);
        if (s != null) {
            s.remove(memberId);
            if (s.isEmpty()) {
                members.remove(group);
            }
        }
    }
}
