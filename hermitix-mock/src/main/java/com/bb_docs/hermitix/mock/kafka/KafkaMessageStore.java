package com.bb_docs.hermitix.mock.server.kafka;

import com.bb_docs.hermitix.mock.server.base.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Kafka 挡板的消息存储（M03a）：topic → 消息列表（append-only）。
 *
 * <p>语义边界（诚实记录）：**缺省内存态**（重启即空）；**可选文件持久化**（M03c 收尾：
 * {@link #enablePersist} 配置 {@code persistDir} 后消息按 JSON 行 append 到
 * {@code <dir>/<topic>.log}，启动重放——重启不丢已收消息）；分区仅为标签（挡板单节点，
 * 无副本/ISR 语义）；每 topic 上限 {@link #MAX_PER_TOPIC} 条（超限丢弃最旧——防内存涨爆）。
 *
 * <p>持久化语义（诚实记录）：每条**同步写**（挡板吞吐可接受）但不逐条 force——
 * 崩溃可能丢尾部（进程正常关闭由 OS 刷盘兜底）；重放按文件名字典序、行序即消息序。
 */
public final class KafkaMessageStore {

    /** 每 topic 最大保留条数（超限丢最旧）。 */
    static final int MAX_PER_TOPIC = 10_000;

    /** 存储的消息（value 为 Produce 请求解析出的原始字节）。 */
    public record StoredMessage(int partition, byte[] key, byte[] value) {
    }

    private final Map<String, List<StoredMessage>> topics = new ConcurrentHashMap<>();
    private final AtomicLong totalAppended = new AtomicLong();

    /** 持久化目录（null = 内存态）；enablePersist 设置。 */
    private volatile Path persistDir;
    private final Object persistLock = new Object();

    /**
     * 开启文件持久化：重放目录内已有 {@code *.log}（topic=文件名去后缀），此后
     * append 同步落盘。重放走内部通道（不回写文件）。
     */
    public void enablePersist(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new IllegalStateException("Kafka 持久化目录创建失败: " + dir, e);
        }
        replay(dir);
        this.persistDir = dir;
    }

    /** 重放已有日志（文件名字典序 × 行序）。 */
    private void replay(Path dir) {
        try (var walk = Files.list(dir)) {
            walk.filter(p -> p.getFileName().toString().endsWith(".log")).sorted().forEach(log -> {
                String topic = log.getFileName().toString().substring(0, log.getFileName().toString().length() - 4);
                try {
                    for (String line : Files.readAllLines(log, StandardCharsets.UTF_8)) {
                        if (line.isBlank()) {
                            continue;
                        }
                        StoredMessage m = decodeLine(line);
                        if (m != null) {
                            appendNoPersist(topic, m);
                        }
                    }
                } catch (IOException e) {
                    throw new IllegalStateException("Kafka 持久化日志重放失败: " + log, e);
                }
            });
        } catch (IOException e) {
            throw new IllegalStateException("Kafka 持久化目录读取失败: " + dir, e);
        }
    }

    /** 追加一条消息；超限丢最旧。返回追加后的该分区总数。 */
    public int append(String topic, int partition, byte[] key, byte[] value) {
        int total = appendNoPersist(topic, new StoredMessage(partition, key, value));
        persistLine(topic, partition, key, value);
        return total;
    }

    /** 内存追加（持久化重放也走此——不回写文件）。 */
    private int appendNoPersist(String topic, StoredMessage m) {
        List<StoredMessage> list = topics.computeIfAbsent(topic, t -> new ArrayList<>());
        synchronized (list) {
            list.add(m.value() == null ? new StoredMessage(m.partition(), m.key(), new byte[0]) : m);
            if (list.size() > MAX_PER_TOPIC) {
                list.remove(0);
            }
            return list.size();
        }
    }

    /** 追加后触发计数（供观测）。 */
    public long totalAppended() {
        return totalAppended.get();
    }

    /** 同步 append 一行 JSON（base64 二进制安全；不逐条 force——崩溃可能丢尾部，挡板可接受）。 */
    private void persistLine(String topic, int partition, byte[] key, byte[] value) {
        Path dir = persistDir;
        if (dir == null) {
            return;
        }
        String line = encodeLine(partition, key, value);
        try {
            synchronized (persistLock) {
                Files.writeString(dir.resolve(topic + ".log"), line + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (IOException e) {
            // 持久化失败不阻断内存态（挡板主路径是内存；日志告警留给运维盯）
            org.slf4j.LoggerFactory.getLogger(KafkaMessageStore.class)
                .warn("Kafka 持久化写盘失败（内存态不受影响）: topic={} — {}", topic, e.toString());
        }
    }

    private static String encodeLine(int partition, byte[] key, byte[] value) {
        return "{\"partition\":" + partition
            + ",\"keyB64\":" + (key == null ? "null" : "\"" + Base64.getEncoder().encodeToString(key) + "\"")
            + ",\"valueB64\":\"" + Base64.getEncoder().encodeToString(value) + "\"}";
    }

    /** 行 → 消息（容错：坏行跳过并告警——持久化日志可能被外部改坏）。 */
    private static StoredMessage decodeLine(String line) {
        try {
            Map<String, Object> j = Json.MAPPER.readValue(line, Map.class);
            int partition = ((Number) j.get("partition")).intValue();
            byte[] key = j.get("keyB64") == null ? null : Base64.getDecoder().decode((String) j.get("keyB64"));
            byte[] value = Base64.getDecoder().decode((String) j.get("valueB64"));
            return new StoredMessage(partition, key, value);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(KafkaMessageStore.class)
                .warn("Kafka 持久化日志坏行跳过: {}", line);
            return null;
        }
    }

    /** 已注册的 topic 列表（produce 过的）。 */
    public List<String> topics() {
        return new ArrayList<>(topics.keySet());
    }

    /** 某 topic 已存储条数（未注册为 0）。 */
    public int count(String topic) {
        List<StoredMessage> list = topics.get(topic);
        return list != null ? list.size() : 0;
    }

    /**
     * 读出某 topic 从 {@code fromOffset} 起的消息片（M03b Fetch 数据源）。
     *
     * <p>offset 语义：挡板的「offset = 该消息在 topic 内的下标」（超限丢弃最旧后下标从 0 重新连续）——
     * 简化模型（真 Kafka offset 单调递增，见分册 K-6）。返回空表 = fromOffset 超出末尾或 topic 未注册。
     *
     * @param fromOffset 起始下标（含）
     * @param maxMessages 上限（简化真 Kafka 的 max_bytes 语义；未消费位置标记）
     * @return 至少一条（fromOffset 合法且未到末尾）；否则空表
     */
    public List<StoredMessage> fetch(String topic, long fromOffset, int maxMessages) {
        List<StoredMessage> list = topics.get(topic);
        if (list == null || fromOffset < 0 || fromOffset >= list.size()) {
            return List.of();
        }
        int from = (int) fromOffset;
        int to = Math.min(list.size(), from + Math.max(1, maxMessages));
        synchronized (list) {
            return new ArrayList<>(list.subList(from, to));
        }
    }
}
