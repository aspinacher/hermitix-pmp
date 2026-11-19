package com.bb_docs.hermitix.orbit.agent.sink;

import java.util.Locale;
import java.util.Map;

/**
 * 按配置装配 {@link SampleWriter}：一处把「数据源类型 + 连接 + 表结构映射」翻译成具体实现。
 *
 * <p>配置键（平台下发、执行机透传，均为字符串）：</p>
 * <ul>
 *   <li>{@code sinkType}：`MYSQL` / `INFLUXDB` / `KAFKA` / `RABBITMQ` / `MQ`；</li>
 *   <li>{@code endpoint}：连接串 / 地址（MySQL 的 jdbc URL；InfluxDB 的 HTTP 基址；
 *       Kafka 的 bootstrap `host:9092`；RabbitMQ 的 `host:5672[/vhost]` 或 `amqp://…`；MQ 的 HTTP 地址）；</li>
 *   <li>{@code target}：MySQL 用不到；InfluxDB 是库名；Kafka / RabbitMQ 是 topic / 队列；MQ 是 topic；</li>
 *   <li>{@code username} / {@code secret}：账号口令 / token（无则留空）；</li>
 *   <li>{@code table}：目标表 / measurement；</li>
 *   <li>{@code columns}：字段映射 `逻辑名:目标名,...`（见 {@link SchemaMapping}）；</li>
 *   <li>{@code batchSize}：批量阈值（默认 100）。</li>
 * </ul>
 */
public final class SampleWriterFactory {

    private SampleWriterFactory() {
    }

    public static SampleWriter create(Map<String, String> config) {
        String type = value(config, "sinkType").toUpperCase(Locale.ROOT);
        String endpoint = value(config, "endpoint");
        String target = value(config, "target");
        String username = value(config, "username");
        String secret = value(config, "secret");
        String table = value(config, "table");
        int batchSize = parseInt(value(config, "batchSize"), 100);
        SchemaMapping mapping = SchemaMapping.parse(value(config, "columns"));
        String tableName = table.isEmpty() ? "perf_sample" : table;
        if ("MYSQL".equals(type)) {
            return new JdbcSampleWriter(endpoint, username, secret, tableName, mapping, batchSize);
        }
        if ("INFLUXDB".equals(type)) {
            return new InfluxSampleWriter(endpoint, target, secret, tableName, mapping, batchSize);
        }
        if ("KAFKA".equals(type)) {
            return new KafkaSampleWriter(endpoint, target, mapping, batchSize);
        }
        if ("RABBITMQ".equals(type)) {
            return new RabbitMqSampleWriter(endpoint, username, secret, target, mapping, batchSize);
        }
        if ("PULSAR".equals(type)) {
            return new PulsarSampleWriter(endpoint, target, secret, mapping, batchSize);
        }
        if ("MQ".equals(type)) {
            return new HttpMqSampleWriter(endpoint, target, mapping, batchSize);
        }
        throw new IllegalArgumentException(
                "不支持的数据源类型：" + type + "（可用 MYSQL/INFLUXDB/KAFKA/RABBITMQ/PULSAR/MQ）");
    }

    private static String value(Map<String, String> config, String key) {
        String value = config.get(key);
        return value == null ? "" : value.trim();
    }

    private static int parseInt(String text, int fallback) {
        try {
            return text.isEmpty() ? fallback : Integer.parseInt(text);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
