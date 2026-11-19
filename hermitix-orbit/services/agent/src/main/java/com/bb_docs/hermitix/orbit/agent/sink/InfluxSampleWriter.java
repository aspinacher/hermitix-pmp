package com.bb_docs.hermitix.orbit.agent.sink;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * **InfluxDB 数据源**：把取样记录以 **line protocol** 经 HTTP 写入。
 *
 * <p>不引 InfluxDB 客户端库（HTTP 就够，省一个依赖）：每条记录一行
 * `measurement,tag=v field=…,field=… <毫秒时间戳>`。measurement 就是配置里的「表名」，
 * tag / field 名来自 {@link SchemaMapping} 的目标名——**字段映射即表结构**。</p>
 *
 * <p>走 **1.x** 的 `POST {endpoint}/write?db={target}&precision=ms`（有口令时带 `Authorization: Token`）。
 * **时间戳精度两边必须一致**：URL 声明 `precision=ms`，行内就发**毫秒**——此前行内乘 10⁶ 发纳秒，
 * 样本会被标到公元 5 万年，按时间窗查询永远查不到（单测只验了行结构没验精度组合，没抓到）。
 * 字符串类字段（label / thread / group）作 **tag**（利于按取样器名聚合），其余作 field。</p>
 *
 * <p><b>Java 8 兼容</b>：用 {@link HttpURLConnection}（不是 Java 11 的 HttpClient）——本包含在要打进
 * 任意 JMeter `lib/ext` 的插件 jar 里。</p>
 */
public final class InfluxSampleWriter implements SampleWriter {

    /** 这几个逻辑字段作 InfluxDB 的 **tag**（可索引、利于 group by）；其余作 field。 */
    private static final Set<String> TAG_LOGICALS = new HashSet<String>(
            Arrays.asList("label", "thread", "group"));

    private final String writeUrl;
    private final String token;
    private final String measurement;
    private final SchemaMapping mapping;
    private final int batchSize;

    private final List<String> buffer = new ArrayList<String>();

    public InfluxSampleWriter(String endpoint, String database, String token, String measurement,
                              SchemaMapping mapping, int batchSize) {
        if (endpoint == null || endpoint.trim().isEmpty()) {
            throw new IllegalArgumentException("InfluxDB 输出缺地址（endpoint）");
        }
        String base = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
        String databaseName;
        try {
            databaseName = URLEncoder.encode(database == null ? "" : database, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            // UTF-8 恒存在；真出现就当没编码（不为它加 checked 异常）
            databaseName = database == null ? "" : database;
        }
        this.writeUrl = base + "/write?db=" + databaseName + "&precision=ms";
        this.token = token;
        this.measurement = SampleWriter.requireIdentifier(measurement, "measurement");
        this.mapping = mapping;
        this.batchSize = batchSize > 0 ? batchSize : 100;
    }

    @Override
    public void open() {
        /* 无连接可建：写入时才发 HTTP */
    }

    @Override
    public void write(List<SampleRecord> records) throws Exception {
        for (SampleRecord record : records) {
            String line = line(measurement, mapping, record);
            if (line != null) {
                buffer.add(line);
            }
        }
        if (buffer.size() >= batchSize) {
            flush();
        }
    }

    @Override
    public void flush() throws Exception {
        if (buffer.isEmpty()) {
            return;
        }
        StringBuilder body = new StringBuilder();
        for (String line : buffer) {
            if (body.length() > 0) {
                body.append('\n');
            }
            body.append(line);
        }
        buffer.clear();

        HttpURLConnection connection = (HttpURLConnection) new URL(writeUrl).openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            if (token != null && !token.trim().isEmpty()) {
                connection.setRequestProperty("Authorization", "Token " + token);
            }
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(payload);
            }
            int code = connection.getResponseCode();
            if (code / 100 != 2) {
                throw new IllegalStateException("InfluxDB 写入失败：HTTP " + code);
            }
        } finally {
            connection.disconnect();
        }
    }

    @Override
    public void close() throws Exception {
        flush();
    }

    /** 测试用：暴露写入 URL（校验「URL 精度声明与行内时间戳」组合的一致性）。 */
    String writeUrlForTest() {
        return writeUrl;
    }

    /**
     * 拼一条 line protocol 行——纯函数，便于单测。**没有 field 时返回 null**（InfluxDB 不收只有 tag 的行）。
     */
    public static String line(String measurement, SchemaMapping mapping, SampleRecord record) {
        Set<String> tags = new LinkedHashSet<String>();
        List<String> fields = new ArrayList<String>();
        List<SchemaMapping.Column> columns = mapping.columns();
        for (int i = 0; i < columns.size(); i++) {
            SchemaMapping.Column column = columns.get(i);
            Object value = column.getter().apply(record);
            if (column.kind() == SchemaMapping.Kind.STRING && TAG_LOGICALS.contains(column.logical())) {
                String text = value == null ? "" : value.toString();
                if (!text.isEmpty()) {
                    tags.add(escape(column.target()) + "=" + escape(text));
                }
            } else {
                fields.add(column.target() + "=" + field(value, column.kind()));
            }
        }
        if (fields.isEmpty()) {
            return null;
        }
        StringBuilder builder = new StringBuilder(measurement);
        for (String tag : tags) {
            builder.append(',').append(tag);
        }
        builder.append(' ').append(join(fields, ","));
        // 毫秒：与写入 URL 的 precision=ms 一致（此前乘 10⁶ 发纳秒，两边不一致）
        builder.append(' ').append(record.timeMillis);
        return builder.toString();
    }

    /** 字段值序列化：整数加 `i` 后缀（InfluxDB 1.x 的整数字面量；不加会被当 float——
     * measurement 已有同名字段为 integer 时类型冲突、**整批写入被拒**），布尔用 true/false，
     * 浮点原样，字符串加引号。 */
    private static String field(Object value, SchemaMapping.Kind kind) {
        if (kind == SchemaMapping.Kind.STRING) {
            return "\"" + (value == null ? "" : value.toString().replace("\\", "\\\\").replace("\"", "\\\"")) + "\"";
        }
        if (value == null) {
            return "0i";
        }
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return value.toString() + "i";
        }
        return value.toString();
    }

    /** tag 的键 / 值转义：逗号、空格、等号加反斜杠。 */
    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace(",", "\\,").replace(" ", "\\ ").replace("=", "\\=");
    }

    private static String join(List<String> values, String separator) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) {
                builder.append(separator);
            }
            builder.append(value);
        }
        return builder.toString();
    }
}
