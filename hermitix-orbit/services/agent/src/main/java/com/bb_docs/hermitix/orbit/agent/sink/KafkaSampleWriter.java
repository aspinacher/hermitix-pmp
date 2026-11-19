package com.bb_docs.hermitix.orbit.agent.sink;

import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * **Kafka 数据源**：把取样记录以 **JSON 数组**投递到 Kafka topic（原生协议，官方客户端）。
 *
 * <p>与 {@link HttpMqSampleWriter} 的分工：MQ/HTTP 面向「有 HTTP 网关的任何队列」零依赖；
 * 本类面向**原生 Kafka**——吞吐高（批量压缩）、不要求接收方起 HTTP 服务。
 * 消息体与 HTTP 版**同一份 JSON 结构**（字段映射即 JSON 字段名），消费端一套代码通吃两条链路；
 * topic 由配置的 {@code target} 给（每条消息一个 topic；样本固定 {@code perf.samples} 习惯，
 * 日志采集走 {@code perf.logs}——由场景配置决定）。</p>
 *
 * <p>客户端参数按「压测旁路」取值：{@code acks=1}（不必等全副本）、{@code linger.ms=50} + {@code
 * compression.type=lz4}（攒批压缩，样本量大时省带宽）、投递失败不重试到死（{@code retries=3}）——
 * 结果输出是旁路，丢了日志里有，不能把压测拖死。批量大小沿用 {@code batchSize}（满即 flush）。</p>
 *
 * <p><b>依赖</b>：{@code kafka-clients} 只进 agent 的 fat-jar（平台不引）；外部 JMeter 场景把
 * kafka-clients 与其传递依赖放进 JMeter 的 {@code lib/}（见 {@code engine/jmeter-plugin} 说明）。</p>
 */
public final class KafkaSampleWriter implements SampleWriter {

    private final Producer<String, String> producer;
    private final String topic;
    private final SchemaMapping mapping;
    private final int batchSize;

    private final List<Map<String, Object>> buffer = new java.util.ArrayList<Map<String, Object>>();

    public KafkaSampleWriter(String bootstrapServers, String topic, SchemaMapping mapping, int batchSize) {
        this(bootstrapServers, topic, mapping, batchSize, null);
    }

    /** 全参构造（测试可注入 producer；{@code extra} 追加/覆盖客户端参数）。 */
    KafkaSampleWriter(String bootstrapServers, String topic, SchemaMapping mapping, int batchSize,
                      Properties extra) {
        if (bootstrapServers == null || bootstrapServers.trim().isEmpty()) {
            throw new IllegalArgumentException("Kafka 输出缺地址（endpoint，形如 host:9092）");
        }
        this.topic = topic == null || topic.trim().isEmpty() ? "perf.samples" : topic.trim();
        this.mapping = mapping;
        this.batchSize = batchSize > 0 ? batchSize : 100;
        Properties props = new Properties();
        props.setProperty(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers.trim());
        props.setProperty(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.setProperty(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.setProperty(ProducerConfig.ACKS_CONFIG, "1");
        props.setProperty(ProducerConfig.RETRIES_CONFIG, "3");
        props.setProperty(ProducerConfig.LINGER_MS_CONFIG, "50");
        props.setProperty(ProducerConfig.COMPRESSION_TYPE_CONFIG, "lz4");
        // key=executionId 走默认 partitioner（murmur2 同 key 同分区）——同一次执行的样本进同一分区（有序）
        if (extra != null) {
            for (String name : extra.stringPropertyNames()) {
                props.setProperty(name, extra.getProperty(name));
            }
        }
        this.producer = new KafkaProducer<String, String>(props);
    }

    @Override
    public void open() {
        /* KafkaProducer 构造即连接池就绪 */
    }

    @Override
    public void write(List<SampleRecord> records) {
        for (SampleRecord record : records) {
            buffer.add(message(mapping, record));
        }
        if (buffer.size() >= batchSize) {
            flushQuietly();
        }
    }

    @Override
    public void flush() {
        if (buffer.isEmpty()) {
            return;
        }
        List<Map<String, Object>> batch = new java.util.ArrayList<Map<String, Object>>(buffer);
        buffer.clear();
        String executionId = String.valueOf(batch.get(0).get("execution_id"));
        String payload = HttpMqSampleWriter.json(batch);
        // key = executionId：同执行同分区（有序）；消息体与 HTTP/MQ 版同构，消费端一套代码
        producer.send(new ProducerRecord<String, String>(topic, executionId, payload));
        producer.flush();
    }

    @Override
    public void close() {
        try {
            flush();
        } finally {
            producer.close();
        }
    }

    /** write 内部达阈值时的冲写：失败不掀取样线程（持续失败由监听器日志暴露）。 */
    private void flushQuietly() {
        try {
            flush();
        } catch (Exception ignored) {
            /* 下一批再试 */
        }
    }

    /** 字段映射 → JSON 对象（与 {@link HttpMqSampleWriter#message} 同构）。 */
    private static Map<String, Object> message(SchemaMapping mapping, SampleRecord record) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        for (SchemaMapping.Column column : mapping.columns()) {
            item.put(column.target(), column.getter().apply(record));
        }
        return item;
    }
}
