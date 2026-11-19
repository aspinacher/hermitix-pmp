package com.bb_docs.hermitix.orbit.agent.sink;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * **RabbitMQ 数据源**：把取样记录以 **JSON 数组**投递到 RabbitMQ（原生协议，官方 amqp-client）。
 *
 * <p>与 {@link HttpMqSampleWriter} 的分工：MQ/HTTP 面向「有 HTTP 网关的任何队列」零依赖；
 * 本类面向**原生 RabbitMQ**——不要求接收方起 HTTP 服务。消息体与 HTTP / Kafka 版**同一份 JSON 结构**
 * （字段映射即 JSON 字段名），消费端一套代码通吃三条链路。</p>
 *
 * <p>投递走**默认交换机**（`""`）以 `routing key = 目标队列`路由——**队列需由消费端预先声明**（本写入器不建队列：
 * 建队列涉及持久化 / 参数一致性，交给消费端更稳）。`endpoint` 可给 `host:5672`、`host:5672/vhost`
 * 或完整 `amqp://user:pass@host:5672/vhost`（默认端口 5672、默认 vhost `/`）；`target` 是队列名。</p>
 *
 * <p><b>依赖</b>：{@code amqp-client} 只进 agent 的 fat-jar（平台不引）；外部 JMeter 场景把 amqp-client
 * 与其传递依赖放进 JMeter 的 {@code lib/}（见 {@code engine/jmeter-plugin} 说明）。</p>
 */
public final class RabbitMqSampleWriter implements SampleWriter {

    private static final Logger LOG = Logger.getLogger(RabbitMqSampleWriter.class.getName());

    private final ConnectionFactory factory;
    private final String queue;
    private final SchemaMapping mapping;
    private final int batchSize;

    private final List<Map<String, Object>> buffer = new ArrayList<Map<String, Object>>();
    /** open() 时建立；未 open 前为 null（flush 直接返回，便于离线单测构造后不连接）。 */
    private Connection connection;
    private Channel channel;

    public RabbitMqSampleWriter(String endpoint, String username, String secret, String queue,
                                SchemaMapping mapping, int batchSize) {
        if (endpoint == null || endpoint.trim().isEmpty()) {
            throw new IllegalArgumentException("RabbitMQ 输出缺地址（endpoint，形如 host:5672）");
        }
        this.queue = queue == null || queue.trim().isEmpty() ? "perf.samples" : queue.trim();
        this.mapping = mapping;
        this.batchSize = batchSize > 0 ? batchSize : 100;
        this.factory = new ConnectionFactory();
        applyEndpoint(factory, endpoint.trim());
        if (username != null && !username.trim().isEmpty()) {
            factory.setUsername(username.trim());
        }
        if (secret != null && !secret.trim().isEmpty()) {
            factory.setPassword(secret);
        }
    }

    /**
     * 解析地址到连接工厂：完整 {@code amqp(s)://…} URI 交给 {@link ConnectionFactory#setUri}；
     * 否则按 `host[:port][/vhost]` 解析（端口默认 5672、vhost 默认 `/`）。
     */
    static void applyEndpoint(ConnectionFactory factory, String endpoint) {
        if (endpoint.startsWith("amqp://") || endpoint.startsWith("amqps://")) {
            try {
                factory.setUri(endpoint);
            } catch (Exception error) {
                throw new IllegalArgumentException(
                        "RabbitMQ 地址非法：" + endpoint + "——" + error.getMessage(), error);
            }
            return;
        }
        String host = endpoint;
        String vhost = "/";
        int slash = host.indexOf('/');
        if (slash >= 0) {
            vhost = host.substring(slash + 1);
            host = host.substring(0, slash);
        }
        int port = 5672;
        int colon = host.lastIndexOf(':');
        if (colon > 0) {
            try {
                port = Integer.parseInt(host.substring(colon + 1));
            } catch (NumberFormatException error) {
                throw new IllegalArgumentException("RabbitMQ 端口非法：" + endpoint, error);
            }
            host = host.substring(0, colon);
        }
        factory.setHost(host);
        factory.setPort(port);
        factory.setVirtualHost(vhost.isEmpty() ? "/" : vhost);
    }

    @Override
    public void open() throws Exception {
        connection = factory.newConnection();
        channel = connection.createChannel();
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
        if (buffer.isEmpty() || channel == null) {
            return;
        }
        List<Map<String, Object>> batch = new ArrayList<Map<String, Object>>(buffer);
        buffer.clear();
        String payload = HttpMqSampleWriter.json(batch);
        AMQP.BasicProperties props = new AMQP.BasicProperties.Builder()
                .contentType("application/json")
                .deliveryMode(1)   // 非持久：结果输出是旁路，不落盘换吞吐
                .build();
        channel.basicPublish("", queue, props, payload.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void close() throws Exception {
        try {
            flush();
        } finally {
            if (channel != null) {
                try {
                    channel.close();
                } catch (Exception ignored) {
                    // 关闭期异常无需处理
                }
            }
            if (connection != null) {
                try {
                    connection.close();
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
            LOG.log(Level.WARNING, "RabbitMQ 投递失败（下批再试）：" + error.getMessage());
        }
    }

    /** 字段映射 → JSON 对象（与 {@link HttpMqSampleWriter#message} / {@link KafkaSampleWriter} 同构）。 */
    private static Map<String, Object> message(SchemaMapping mapping, SampleRecord record) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        for (SchemaMapping.Column column : mapping.columns()) {
            item.put(column.target(), column.getter().apply(record));
        }
        return item;
    }
}
