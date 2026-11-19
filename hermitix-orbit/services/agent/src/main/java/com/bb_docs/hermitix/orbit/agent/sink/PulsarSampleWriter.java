package com.bb_docs.hermitix.orbit.agent.sink;

import org.apache.pulsar.client.api.AuthenticationFactory;
import org.apache.pulsar.client.api.ClientBuilder;
import org.apache.pulsar.client.api.Producer;
import org.apache.pulsar.client.api.PulsarClient;
import org.apache.pulsar.client.api.Schema;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * **Apache Pulsar 数据源**：把取样记录以 **JSON 数组**投递到 Pulsar（原生协议，官方 pulsar-client）。
 *
 * <p>与 {@link RabbitMqSampleWriter} / {@link KafkaSampleWriter} 同构：消息体是**同一份 JSON 结构**
 * （字段映射即 JSON 字段名），消费端一套代码通吃各条链路。整批合成一条消息发出（数组），不做逐条往返。</p>
 *
 * <p>`endpoint` 是 **serviceUrl**（如 `pulsar://host:6650` 或 `pulsar+ssl://host:6651`）；`target` 是
 * **topic**（全名，如 `persistent://public/default/perf.samples`，缺省用这个）；`secret` 可选——给了就当
 * **JWT token** 认证（`AuthenticationFactory.token`）。</p>
 *
 * <p><b>依赖</b>：{@code pulsar-client} 只进 agent 的 fat-jar（平台不引）；外部 JMeter 场景把 pulsar-client
 * 与其传递依赖放进 JMeter 的 {@code lib/}（见 {@code engine/jmeter-plugin} 说明）。</p>
 */
public final class PulsarSampleWriter implements SampleWriter {

    private static final Logger LOG = Logger.getLogger(PulsarSampleWriter.class.getName());
    private static final String DEFAULT_TOPIC = "persistent://public/default/perf.samples";

    private final String serviceUrl;
    private final String token;
    private final String topic;
    private final SchemaMapping mapping;
    private final int batchSize;
    private final List<Map<String, Object>> buffer = new ArrayList<Map<String, Object>>();

    /** open() 时建立；未 open 前为 null（便于离线单测构造后不连接）。 */
    private PulsarClient client;
    private Producer<byte[]> producer;

    public PulsarSampleWriter(String endpoint, String target, String token, SchemaMapping mapping, int batchSize) {
        if (endpoint == null || endpoint.trim().isEmpty()) {
            throw new IllegalArgumentException("Pulsar 输出缺地址（endpoint，形如 pulsar://host:6650）");
        }
        this.serviceUrl = endpoint.trim();
        this.topic = target == null || target.trim().isEmpty() ? DEFAULT_TOPIC : target.trim();
        this.token = token == null || token.trim().isEmpty() ? null : token.trim();
        this.mapping = mapping;
        this.batchSize = batchSize > 0 ? batchSize : 100;
    }

    /** 目标 serviceUrl（供单测断言）。 */
    String serviceUrl() {
        return serviceUrl;
    }

    /** 目标 topic（供单测断言）。 */
    String topic() {
        return topic;
    }

    @Override
    public void open() throws Exception {
        ClientBuilder builder = PulsarClient.builder().serviceUrl(serviceUrl);
        if (token != null) {
            builder.authentication(AuthenticationFactory.token(token));
        }
        client = builder.build();
        producer = client.newProducer(Schema.BYTES).topic(topic).create();
    }

    @Override
    public void write(List<SampleRecord> records) throws Exception {
        for (SampleRecord record : records) {
            buffer.add(message(mapping, record));
        }
        if (buffer.size() >= batchSize) {
            flushQuietly();
        }
    }

    @Override
    public void flush() throws Exception {
        if (buffer.isEmpty() || producer == null) {
            return;
        }
        List<Map<String, Object>> batch = new ArrayList<Map<String, Object>>(buffer);
        buffer.clear();
        producer.send(HttpMqSampleWriter.json(batch).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void close() throws Exception {
        try {
            flush();
        } finally {
            if (producer != null) {
                try {
                    producer.close();
                } catch (Exception ignored) {
                    // 关闭期异常无需处理
                }
            }
            if (client != null) {
                try {
                    client.close();
                } catch (Exception ignored) {
                    // 同上
                }
            }
        }
    }

    /** write 内部达阈值时的冲写：失败不掀取样线程（持续失败由监听器日志暴露）。 */
    private void flushQuietly() {
        try {
            flush();
        } catch (Exception error) {
            LOG.log(Level.WARNING, "Pulsar 投递失败（下批再试）：" + error.getMessage());
        }
    }

    /** 字段映射 → JSON 对象（与 RabbitMQ / Kafka / HTTP-MQ 版同构）。 */
    private static Map<String, Object> message(SchemaMapping mapping, SampleRecord record) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        for (SchemaMapping.Column column : mapping.columns()) {
            item.put(column.target(), column.getter().apply(record));
        }
        return item;
    }
}
