package com.bb_docs.hermitix.orbit.agent.sink;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 结果输出（后端监听器）的**纯逻辑**单测：字段映射、行协议、SQL 拼装、JSON 载荷。
 * 不碰网络 / 数据库——那些是运行期的事，这里只保证「配置 → 输出」这段转换是对的。
 */
class SinkTests {

    private static SampleRecord sample() {
        SampleRecord record = new SampleRecord();
        record.timeMillis = 1_700_000_000_000L;
        record.label = "登录";
        record.elapsedMs = 12;
        record.latencyMs = 3;
        record.responseCode = "200";
        record.success = true;
        record.threadName = "线程-1";
        record.bytes = 128;
        record.url = "http://x/login";
        record.executionId = 7;
        return record;
    }

    @Test
    void 字段映射默认与自定义都按配置顺序() {
        SchemaMapping fallback = SchemaMapping.parse("");
        assertTrue(fallback.targets().contains("ts"), "默认映射应含 ts");

        SchemaMapping mapping = SchemaMapping.parse("time:ts,label:name,elapsed:rt");
        assertEquals(List.of("ts", "name", "rt"), mapping.targets());
        Object[] values = mapping.values(sample());
        assertEquals(1_700_000_000_000L, values[0]);
        assertEquals("登录", values[1]);
        assertEquals(12L, values[2]);
    }

    @Test
    void 未知字段名快速失败() {
        assertThrows(IllegalArgumentException.class, () -> SchemaMapping.parse("time:ts,nope:x"));
    }

    @Test
    void MySQL的insert语句按映射拼列() {
        SchemaMapping mapping = SchemaMapping.parse("time:ts,label:name,elapsed:rt");
        JdbcSampleWriter writer = new JdbcSampleWriter("jdbc:mysql://h/db", "u", "p", "perf_sample", mapping, 100);
        assertEquals("insert into perf_sample (ts, name, rt) values (?, ?, ?)", writer.insertSql());
    }

    @Test
    void 非法表名被拒() {
        SchemaMapping mapping = SchemaMapping.parse("");
        assertThrows(IllegalArgumentException.class,
                () -> new JdbcSampleWriter("jdbc:mysql://h/db", "u", "p", "perf_sample; drop table x", mapping, 100));
    }

    @Test
    void Pulsar输出缺地址被拒且topic缺省回落全名() {
        SchemaMapping mapping = SchemaMapping.parse("");
        PulsarSampleWriter writer = new PulsarSampleWriter("pulsar://h:6650", "", null, mapping, 100);
        assertEquals("pulsar://h:6650", writer.serviceUrl());
        assertEquals("persistent://public/default/perf.samples", writer.topic(), "缺省 topic 应回落全名");
        assertEquals("my/topic", new PulsarSampleWriter("pulsar://h:6650", "my/topic", "tok", mapping, 100).topic());
        assertThrows(IllegalArgumentException.class,
                () -> new PulsarSampleWriter("  ", "t", null, mapping, 100));
    }

    @Test
    void InfluxDB行协议把字符串字段当标签其余当值() {
        SchemaMapping mapping = SchemaMapping.parse("time:ts,label:label,elapsed:elapsed,success:ok,url:url");
        String line = InfluxSampleWriter.line("perf_sample", mapping, sample());
        // measurement,tag=v 后面跟 field=…，末列是毫秒时间戳（与写入 URL 的 precision=ms 一致）
        assertTrue(line.startsWith("perf_sample,label=登录 "), line);
        // 整数字段必须带 i 后缀：不带会被 InfluxDB 当 float，同名字段已存在 integer 时整批写入被拒
        assertTrue(line.contains("elapsed=12i"), line);
        assertTrue(line.contains("ok=true"), line);
        assertTrue(line.contains("url=\"http://x/login\""), line);
        assertTrue(line.endsWith(" " + 1_700_000_000_000L), line);
    }

    @Test
    void InfluxDB时间戳精度与写入URL一致() {
        // URL 声明 precision=ms → 行内时间戳必须是毫秒原值（曾经行内发纳秒、样本落到公元 5 万年）
        InfluxSampleWriter writer = new InfluxSampleWriter("http://influx:8086", "jmeter",
                "", "perf_sample", SchemaMapping.parse("time:ts,label:label,elapsed:rt"), 100);
        String writeUrl = writer.writeUrlForTest();
        assertTrue(writeUrl.endsWith("precision=ms"), writeUrl);
        String line = InfluxSampleWriter.line("perf_sample",
                SchemaMapping.parse("time:ts,label:label,elapsed:rt"), sample());
        assertEquals("1700000000000", line.substring(line.lastIndexOf(' ') + 1), line);
    }

    @Test
    void 只有标签没有值时不产出行() {
        SchemaMapping mapping = SchemaMapping.parse("label:label");
        assertNull(InfluxSampleWriter.line("m", mapping, sample()));
    }

    @Test
    void MQ载荷按目标名做JSON键() {
        SchemaMapping mapping = SchemaMapping.parse("time:ts,label:name,success:ok");
        Map<String, Object> message = HttpMqSampleWriter.message(mapping, sample());
        assertEquals(1_700_000_000_000L, message.get("ts"));
        assertEquals("登录", message.get("name"));
        assertEquals(Boolean.TRUE, message.get("ok"));
    }

    @Test
    void MQ的JSON序列化自拼且正确转义() {
        Map<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("ts", 1700000000000L);
        row.put("label", "登录\"测试\"");
        row.put("ok", true);
        assertEquals("[{\"ts\":1700000000000,\"label\":\"登录\\\"测试\\\"\",\"ok\":true}]",
                HttpMqSampleWriter.json(List.of(row)));
    }

    @Test
    void RabbitMQ地址解析支持端口与vhost() {
        com.rabbitmq.client.ConnectionFactory factory = new com.rabbitmq.client.ConnectionFactory();
        RabbitMqSampleWriter.applyEndpoint(factory, "mq.host:5673/qa");
        assertEquals("mq.host", factory.getHost());
        assertEquals(5673, factory.getPort());
        assertEquals("qa", factory.getVirtualHost());
    }

    @Test
    void RabbitMQ地址默认端口与vhost() {
        com.rabbitmq.client.ConnectionFactory factory = new com.rabbitmq.client.ConnectionFactory();
        RabbitMqSampleWriter.applyEndpoint(factory, "mq.host");
        assertEquals("mq.host", factory.getHost());
        assertEquals(5672, factory.getPort());
        assertEquals("/", factory.getVirtualHost());
    }

    @Test
    void RabbitMQ缺地址快速失败() {
        assertThrows(IllegalArgumentException.class, () -> new RabbitMqSampleWriter(
                "", "u", "p", "q", SchemaMapping.parse("label:label"), 100));
    }

    @Test
    void 工厂按类型装配RabbitMQ() {
        SampleWriter writer = SampleWriterFactory.create(Map.of(
                "sinkType", "rabbitmq", "endpoint", "mq.host:5672", "target", "perf.samples"));
        assertTrue(writer instanceof RabbitMqSampleWriter, "小写类型也应识别：" + writer.getClass());
    }
}
