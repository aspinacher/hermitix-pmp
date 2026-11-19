package com.bb_docs.hermitix.orbit.agent.sink;

import java.util.List;

/**
 * 取样结果的**输出端**：后端监听器把记录交给它，落到具体数据源。
 *
 * <p>实现要自行处理**缓冲与批量**（{@link #write} 会被高频调用），并在 {@link #close()} 时冲干净。
 * 实现：{@link JdbcSampleWriter}（MySQL，JDBC 批量插入）、{@link InfluxSampleWriter}（InfluxDB，
 * HTTP line protocol）、{@link KafkaSampleWriter}（原生 Kafka）、{@link RabbitMqSampleWriter}（原生 RabbitMQ）、
 * {@link HttpMqSampleWriter}（MQ/HTTP，JSON 投递——面向任何 HTTP 网关）。后四者消息体**同构**（一套消费端通吃）。</p>
 * 由 {@link SampleWriterFactory} 按配置装配。
 */
public interface SampleWriter extends AutoCloseable {

    /** 建立连接 / 准备语句（执行开始前调用一次）。 */
    void open() throws Exception;

    /** 写入一批记录（内部缓冲，达批量阈值即落库 / 发送）。 */
    void write(List<SampleRecord> records) throws Exception;

    /** 把缓冲里的记录冲出去（执行结束、关闭前调用）。 */
    void flush() throws Exception;

    /** 冲干净并释放连接。 */
    @Override
    void close() throws Exception;

    /** 校验目标标识符（表名 / 列名）：只允许字母、数字、下划线、点——防配置把 SQL 拼歪。 */
    static String requireIdentifier(String value, String what) {
        if (value == null || !value.matches("[A-Za-z_][A-Za-z0-9_.]*")) {
            throw new IllegalArgumentException(what + "不是合法标识符：" + value);
        }
        return value;
    }
}
