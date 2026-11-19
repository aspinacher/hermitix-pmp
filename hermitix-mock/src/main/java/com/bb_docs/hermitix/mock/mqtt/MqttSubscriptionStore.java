package com.bb_docs.hermitix.mock.server.mqtt;

import io.netty.channel.Channel;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MQTT 订阅存储（M11）：topic filter → 订阅者 channel 集合。
 *
 * <p>通配符语义（MQTT 3.1.1）：`#` 多层（父层）、`+` 单层、严格字面。
 * 匹配在 **PUBLISH 时**做（把消息 topic 与所有 filter 比）——挡板规模小，
 * 反查表（filter 索引）属过度设计，遍历即可。
 *
 * <p>单进程内存态（重启即空）；不持久化 QoS>0 的会话状态（最小可交付只做 QoS0）。
 */
final class MqttSubscriptionStore {

    /** filter → 订阅者 channel（identity key，防同 id 覆盖）。 */
    private final Map<String, Set<Channel>> filters = new ConcurrentHashMap<>();

    /** retain 保留消息（broker 级，**跨连接存活**——M11 retain）：topic → 最近一条 payload。 */
    private final Map<String, byte[]> retained = new ConcurrentHashMap<>();

    /** will 遗嘱消息（M11 will）：channel → topic + payload（DISCONNECT 正常断开即清 ⇒ 不发）。 */
    private final Map<Channel, Map.Entry<String, byte[]>> wills = new ConcurrentHashMap<>();

    void subscribe(String filter, Channel ch) {
        filters.computeIfAbsent(filter, f -> ConcurrentHashMap.newKeySet()).add(ch);
    }

    void unsubscribe(String filter, Channel ch) {
        Set<Channel> set = filters.get(filter);
        if (set != null) {
            set.remove(ch);
            if (set.isEmpty()) {
                filters.remove(filter);
            }
        }
    }

    /** 连接断开：从所有 filter 摘除（断连清理）。 */
    void removeClient(Channel ch) {
        for (Set<Channel> set : filters.values()) {
            set.remove(ch);
        }
        filters.values().removeIf(Set::isEmpty);
    }

    /** retain：保留最近一条（空 payload = 清除保留）。 */
    void retain(String topic, byte[] payload) {
        if (payload == null || payload.length == 0) {
            retained.remove(topic);
        } else {
            retained.put(topic, payload.clone());
        }
    }

    /**
     * 订阅成功后立即下发保留消息（retain 语义）：按订阅 filter 匹配 retained 表，
     * 命中即组 PUBLISH 帧返回（调用方负责写连接）。
     *
     * @return topic → payload（可能多条——通配 filter 命中多个保留消息）
     */
    java.util.Map<String, byte[]> retainedFor(String filter) {
        java.util.Map<String, byte[]> out = new java.util.TreeMap<>();
        for (var e : retained.entrySet()) {
            if (topicMatches(filter, e.getKey())) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** 匹配 topic 的所有订阅者（遍历 filter；无订阅返回空集）。 */
    Set<Channel> match(String topic) {
        Set<Channel> out = ConcurrentHashMap.newKeySet();
        for (var e : filters.entrySet()) {
            if (topicMatches(e.getKey(), topic)) {
                out.addAll(e.getValue());
            }
        }
        return out;
    }

    int filterCount() {
        return filters.size();
    }

    // ===== will 遗嘱（M11 will） =====

    /** CONNECT 登记遗嘱（payload 顺序：clientId → will topic → will message）。 */
    void setWill(Channel ch, String topic, byte[] payload) {
        wills.put(ch, Map.entry(topic, payload));
    }

    /** 正常 DISCONNECT：摘除遗嘱（MQTT 语义：优雅断开**不发**遗嘱）。 */
    void clearWill(Channel ch) {
        wills.remove(ch);
    }

    /**
     * 连接断开时取遗嘱并摘除（**仅异常断路径调**——正常 DISCONNECT 已先 clearWill）。
     *
     * @return topic + payload；无遗嘱返回 null
     */
    Map.Entry<String, byte[]> takeWill(Channel ch) {
        return wills.remove(ch);
    }

    /** MQTT filter 匹配：`#` 结尾多层、`+` 单层、其余字面。 */
    static boolean topicMatches(String filter, String topic) {
        String[] f = filter.split("/");
        String[] t = topic.split("/");
        for (int i = 0; i < f.length; i++) {
            if ("#".equals(f[i])) {
                return true;    // # 必须在最后层（违反时按宽容处理）
            }
            if (i >= t.length) {
                return false;
            }
            if (!"+".equals(f[i]) && !f[i].equals(t[i])) {
                return false;
            }
        }
        return f.length == t.length;
    }
}
