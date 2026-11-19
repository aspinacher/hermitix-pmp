package com.bb_docs.hermitix.orbit.agent.sink;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **MQ / HTTP 数据源**：把取样记录以 **JSON 数组** POST 到配置的地址——覆盖「消息队列」这条链路。
 *
 * <p>为什么走 HTTP：不同 MQ（Kafka / RabbitMQ / RocketMQ / Pulsar…）各有客户端 SDK，把它们的库全塞进
 * 执行机会很重。这里以**通用 HTTP 投递**为默认实现——多数 MQ 都有 HTTP 网关 / 桥接，或直接落到一个转发
 * 服务；字段映射即 JSON 字段名（`target` 名），topic 放在 `X-Hermitix-Topic` 头里交给接收端路由。</p>
 *
 * <p>要接原生协议（Kafka 等）时，实现 {@link SampleWriter} 再在 {@link SampleWriterFactory} 里注册即可，
 * 监听器与配置面不用动。</p>
 *
 * <p><b>Java 8 兼容</b>：JSON 自己拼、HTTP 用 {@link HttpURLConnection}——本包除 JMeter 外零依赖，
 * 好塞进任意 JMeter 的 `lib/ext`。</p>
 */
public final class HttpMqSampleWriter implements SampleWriter {

    private final String endpoint;
    private final String topic;
    private final SchemaMapping mapping;
    private final int batchSize;

    private final List<Map<String, Object>> buffer = new ArrayList<Map<String, Object>>();

    public HttpMqSampleWriter(String endpoint, String topic, SchemaMapping mapping, int batchSize) {
        if (endpoint == null || endpoint.trim().isEmpty()) {
            throw new IllegalArgumentException("MQ/HTTP 输出缺地址（endpoint）");
        }
        this.endpoint = endpoint;
        this.topic = topic == null ? "" : topic;
        this.mapping = mapping;
        this.batchSize = batchSize > 0 ? batchSize : 100;
    }

    @Override
    public void open() {
        /* 无连接可建：写入时才发 HTTP */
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
    public void flush() throws Exception {
        if (buffer.isEmpty()) {
            return;
        }
        List<Map<String, Object>> batch = new ArrayList<Map<String, Object>>(buffer);
        buffer.clear();
        byte[] payload = json(batch).getBytes(StandardCharsets.UTF_8);

        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (!topic.isEmpty()) {
                connection.setRequestProperty("X-Hermitix-Topic", topic);
            }
            connection.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(payload);
            }
            int code = connection.getResponseCode();
            if (code / 100 != 2) {
                throw new IllegalStateException("MQ/HTTP 投递失败：HTTP " + code);
            }
        } finally {
            connection.disconnect();
        }
    }

    @Override
    public void close() throws Exception {
        flush();
    }

    /** write 内部达阈值时的冲写：失败不该把取样线程掀了（持续失败由监听器的日志暴露），这里吞掉异常。 */
    private void flushQuietly() {
        try {
            flush();
        } catch (Exception ignored) {
            /* 下一批再试 */
        }
    }

    /** 把一条记录按字段映射转成 JSON 对象（纯函数，便于单测）。 */
    public static Map<String, Object> message(SchemaMapping mapping, SampleRecord record) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        for (SchemaMapping.Column column : mapping.columns()) {
            item.put(column.target(), column.getter().apply(record));
        }
        return item;
    }

    /**
     * 把一批记录序列化成 JSON 数组（值都是标量）。
     *
     * <p>**自己拼、不引 Jackson**：这样 sink 包除 JMeter 本身外**零依赖**，才能被外部 JMeter 单独加载。</p>
     */
    static String json(List<Map<String, Object>> rows) {
        StringBuilder builder = new StringBuilder("[");
        for (int index = 0; index < rows.size(); index++) {
            if (index > 0) {
                builder.append(',');
            }
            builder.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> entry : rows.get(index).entrySet()) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                builder.append(quote(entry.getKey())).append(':').append(scalar(entry.getValue()));
            }
            builder.append('}');
        }
        return builder.append(']').toString();
    }

    private static String scalar(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        return quote(value.toString());
    }

    private static String quote(String text) {
        StringBuilder builder = new StringBuilder("\"");
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character == '"') {
                builder.append("\\\"");
            } else if (character == '\\') {
                builder.append("\\\\");
            } else if (character == '\n') {
                builder.append("\\n");
            } else if (character == '\r') {
                builder.append("\\r");
            } else if (character == '\t') {
                builder.append("\\t");
            } else if (character < 0x20) {
                builder.append(String.format("\\u%04x", (int) character));
            } else {
                builder.append(character);
            }
        }
        return builder.append('"').toString();
    }
}
