package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * Kafka 消息输出端（docs/31 #26、docs/32 MDU-13）：每行一条消息发给 topic。
 *
 * <p>参数：{@code topic}、{@code bootstrap}（均必填）、{@code key}（消息键取哪个
 * 字段，默认行号文本——同键同分区，重跑顺序稳定）、{@code format}
 * （{@code json}(默认)/{@code csv}）、{@code acks}（默认 {@code all}）。
 *
 * <p>**为什么用反射而不是 import kafka-clients**（docs/32 决策 5 的落地形态）：
 * 本机离线、kafka-clients 不在本地 Maven 仓库，编译期依赖会挡住整个项目构建；
 * 且重依赖本就不该进 shaded jar（主包保持轻）。改成按类名反射装载后：
 * ① 构建零依赖；② 运行时缺 jar 时报中文指路（"NoClassDefFound" 对用户无意义）；
 * ③ 谁要真用，把 kafka-clients 放 classpath 即可——**编译期与运行期解耦**。
 *
 * <p>代价：反射失去编译期类型检查。换来的实测价值：整个仓库离线可构建、可发布，
 * 而 Kafka 只影响用它的那部分人。反射调用集中在 {@link #call}/构造两处，出错
 * 一律包成中文 IllegalStateException。
 */
public final class KafkaSink implements Sink {

    private static final String PRODUCER = "org.apache.kafka.clients.producer.KafkaProducer";
    private static final String RECORD = "org.apache.kafka.clients.producer.ProducerRecord";
    private static final String STRING_SER =
            "org.apache.kafka.common.serialization.StringSerializer";

    private String topic;
    private String bootstrap;
    private String keyField;
    private boolean json = true;
    private Object producer;               // KafkaProducer<String,String>（反射持有）
    private Method send;
    private Method flushMethod;
    private Method closeMethod;
    private final List<Object> pending = new java.util.ArrayList<>();

    @Override
    public String type() {
        return "kafka";
    }

    @Override
    public void open(SinkContext ctx) {
        Map<String, Object> options = ctx.options();
        topic = text(options.get("topic"));
        bootstrap = text(options.get("bootstrap"));
        if (topic == null || topic.isBlank()) {
            throw new IllegalArgumentException("kafka 输出缺少 topic 参数");
        }
        if (bootstrap == null || bootstrap.isBlank()) {
            throw new IllegalArgumentException("kafka 输出缺少 bootstrap 参数（如 10.0.0.5:9092）");
        }
        keyField = text(options.get("key"));
        json = !"csv".equalsIgnoreCase(
                options.get("format") == null ? "json" : String.valueOf(options.get("format")));

        Properties props = new Properties();
        props.put("bootstrap.servers", bootstrap);
        props.put("key.serializer", STRING_SER);
        props.put("value.serializer", STRING_SER);
        props.put("acks", options.get("acks") == null ? "all" : String.valueOf(options.get("acks")));
        props.put("retries", 3);
        try {
            Class<?> producerClass = Class.forName(PRODUCER);
            producer = producerClass.getConstructor(Properties.class).newInstance(props);
            send = producerClass.getMethod("send", Class.forName(RECORD));
            flushMethod = producerClass.getMethod("flush");
            closeMethod = producerClass.getMethod("close", Duration.class);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Kafka 客户端类不在运行 classpath 上"
                    + "（kafka-clients 是 provided 依赖，不随 jar 分发）——把 kafka-clients jar"
                    + "（3.x 即可）放到 classpath 再跑；或改用 --executor 的远程节点装载");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("创建 Kafka 生产者失败（bootstrap=" + bootstrap
                    + "）：" + e.getMessage(), e);
        }
    }

    @Override
    public void write(RowData row) {
        String key = keyField != null ? valueOf(row, keyField)
                : Long.toString(row.rowIndex());
        String body = json ? toJson(row) : toCsv(row);
        try {
            pending.add(call(send, newRecord(key, body)));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("发送 Kafka 消息失败（topic=" + topic
                    + "，bootstrap=" + bootstrap + "）：" + e.getMessage(), e);
        }
    }

    @Override
    public void flush() {
        callQuiet(flushMethod);
    }

    @Override
    public void close() {
        if (producer == null) {
            return;
        }
        try {
            // 等确认：交付数据宁可慢不可丢（acks=all 的语义要落到 close 才完整）
            callQuiet(closeMethod, Duration.ofSeconds(30));
            for (Object f : pending) {
                if (f instanceof java.util.concurrent.Future<?> future) {
                    future.get(30, TimeUnit.SECONDS);
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("等待 Kafka 发送确认失败（topic=" + topic
                    + "）：" + e.getMessage(), e);
        }
    }

    /** 反射调用统一入口（错误包中文）。 */
    private Object call(Method m, Object arg) throws ReflectiveOperationException {
        return m.invoke(producer, arg);
    }

    /** 安静的 close 侧调用（不因 get 失败而掩盖原异常时用）。 */
    private void callQuiet(Method m, Object... args) {
        try {
            m.invoke(producer, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Kafka 操作失败（topic=" + topic + "）："
                    + e.getMessage(), e);
        }
    }

    private Object newRecord(String key, String value) throws ReflectiveOperationException {
        return Class.forName(RECORD)
                .getConstructor(String.class, String.class, String.class)
                .newInstance(topic, key, value);
    }

    private static String valueOf(RowData row, String field) {
        Value value = row.value(field);
        return value == null || value.asText() == null ? "" : value.asText();
    }

    /**
     * 公开序列化入口（包级测试用，也与 open/write 走同一实现——不另写一份
     * 免得「测试验的格式」与「真跑的格式」漂移）。
     */
    static String jsonOf(RowData row) {
        return toJson(row);
    }

    static String csvOf(RowData row) {
        return toCsv(row);
    }

    /** 一行一个 JSON 对象（键为字段名）——消费侧按名字取，不看位置。 */
    private static String toJson(RowData row) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (RowData.NamedValue nv : row.values()) {
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append(quote(nv.name())).append(": ").append(quote(
                    nv.value() == null || nv.value().asText() == null
                            ? "" : nv.value().asText()));
        }
        return sb.append('}').toString();
    }

    private static String toCsv(RowData row) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (RowData.NamedValue nv : row.values()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(nv.value() == null || nv.value().asText() == null
                    ? "" : nv.value().asText());
        }
        return sb.toString();
    }

    /** JSON 字面量转义（控制字符按字符码拼 4 位十六进制，防字面量被吞——坑 14 同款）。 */
    private static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append((char) 92).append('"');
                case (char) 92 -> sb.append((char) 92).append((char) 92);
                case (char) 10 -> sb.append((char) 92).append('n');
                case (char) 13 -> sb.append((char) 92).append('r');
                case (char) 9 -> sb.append((char) 92).append('t');
                default -> {
                    if (c < 0x20) {
                        sb.append((char) 92).append('u')
                                .append(String.format("%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
