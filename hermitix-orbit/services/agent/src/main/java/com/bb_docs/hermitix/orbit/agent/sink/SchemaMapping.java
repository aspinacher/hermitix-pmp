package com.bb_docs.hermitix.orbit.agent.sink;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * **字段映射**：把「平台逻辑字段名」映射到目标存储的列名 / tag 名——这就是「支持配置表结构」的落点。
 *
 * <p>配置形态：`time:ts,label:label,elapsed:rt,success:ok`（逗号分隔的 `逻辑名:目标名`）。
 * 留空则用 {@link #DEFAULT_SPEC}（与随仓库的 MySQL 示例表对齐）。写出时按**配置顺序**给列，
 * 因此换一张表、加一列、改列名都只是改这一串配置，**代码不用动**。</p>
 *
 * <p>逻辑字段分三类：{@link Kind#LONG}/{@link Kind#DOUBLE}/{@link Kind#BOOL} 是**值**（InfluxDB 的 field），
 * {@link Kind#STRING} 是**标签**（InfluxDB 的 tag；JDBC 里仍是普通列）。未知逻辑名**直接报错**
 * （快速失败好过静默少写字段）。</p>
 *
 * <p><b>源码限用 Java 8</b>：本包要打成能塞进任意 JMeter 的 `lib/ext` 的插件 jar，
 * 不能在 Java 9+ 的语法 / API 上打转（见 `engine/jmeter-plugin/pom.xml`）。</p>
 */
public final class SchemaMapping {

    /** 逻辑字段的取值类型（决定写出时如何序列化）。 */
    public enum Kind { STRING, LONG, DOUBLE, BOOL }

    /** 一个逻辑字段的定义：名字 + 类型 + 从记录里取值。 */
    private static final class Field {
        final String name;
        final Kind kind;
        final Function<SampleRecord, Object> getter;

        Field(String name, Kind kind, Function<SampleRecord, Object> getter) {
            this.name = name;
            this.kind = kind;
            this.getter = getter;
        }
    }

    /** 可用逻辑字段表（键是配置里写的逻辑名）。 */
    private static final Map<String, Field> AVAILABLE = new LinkedHashMap<String, Field>();

    static {
        AVAILABLE.put("time", new Field("time", Kind.LONG, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return Long.valueOf(r.timeMillis);
            }
        }));
        AVAILABLE.put("label", new Field("label", Kind.STRING, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return r.label;
            }
        }));
        AVAILABLE.put("elapsed", new Field("elapsed", Kind.LONG, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return Long.valueOf(r.elapsedMs);
            }
        }));
        AVAILABLE.put("latency", new Field("latency", Kind.LONG, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return Long.valueOf(r.latencyMs);
            }
        }));
        AVAILABLE.put("connect", new Field("connect", Kind.LONG, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return Long.valueOf(r.connectMs);
            }
        }));
        AVAILABLE.put("responseCode", new Field("responseCode", Kind.STRING, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return r.responseCode;
            }
        }));
        AVAILABLE.put("success", new Field("success", Kind.BOOL, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return Boolean.valueOf(r.success);
            }
        }));
        AVAILABLE.put("thread", new Field("thread", Kind.STRING, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return r.threadName;
            }
        }));
        AVAILABLE.put("group", new Field("group", Kind.STRING, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return r.groupThreads;
            }
        }));
        AVAILABLE.put("bytes", new Field("bytes", Kind.LONG, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return Long.valueOf(r.bytes);
            }
        }));
        AVAILABLE.put("sentBytes", new Field("sentBytes", Kind.LONG, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return Long.valueOf(r.sentBytes);
            }
        }));
        AVAILABLE.put("url", new Field("url", Kind.STRING, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return r.url;
            }
        }));
        AVAILABLE.put("failureMessage", new Field("failureMessage", Kind.STRING, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return r.failureMessage;
            }
        }));
        AVAILABLE.put("executionId", new Field("executionId", Kind.LONG, new Function<SampleRecord, Object>() {
            @Override
            public Object apply(SampleRecord r) {
                return Long.valueOf(r.executionId);
            }
        }));
    }

    /** 默认映射（与 `docs/03_用户手册/05_性能测试.md` 里压测样本的落库列对齐）。 */
    public static final String DEFAULT_SPEC =
            "time:ts,label:label,elapsed:elapsed,responseCode:response_code,success:success,"
                    + "thread:thread_name,bytes:bytes,latency:latency,url:url,executionId:execution_id";

    /** 一个已解析的列：逻辑名 + 目标名 + 类型 + 取值。 */
    public static final class Column {
        private final String logical;
        private final String target;
        private final Kind kind;
        private final Function<SampleRecord, Object> getter;

        Column(String logical, String target, Kind kind, Function<SampleRecord, Object> getter) {
            this.logical = logical;
            this.target = target;
            this.kind = kind;
            this.getter = getter;
        }

        public String logical() {
            return logical;
        }

        public String target() {
            return target;
        }

        public Kind kind() {
            return kind;
        }

        public Function<SampleRecord, Object> getter() {
            return getter;
        }
    }

    private final List<Column> columns;

    private SchemaMapping(List<Column> columns) {
        this.columns = columns;
    }

    /** 解析 `逻辑名:目标名,...`；空串用 {@link #DEFAULT_SPEC}。未知逻辑名 / 缺目标名报错。 */
    public static SchemaMapping parse(String spec) {
        String text = spec == null || spec.trim().isEmpty() ? DEFAULT_SPEC : spec.trim();
        List<Column> columns = new ArrayList<Column>();
        for (String part : text.split(",")) {
            String item = part.trim();
            if (item.isEmpty()) {
                continue;
            }
            int sep = item.indexOf(':');
            String logical = (sep < 0 ? item : item.substring(0, sep)).trim();
            String target = (sep < 0 ? item : item.substring(sep + 1)).trim();
            Field field = AVAILABLE.get(logical);
            if (field == null) {
                throw new IllegalArgumentException("未知的结果字段逻辑名：" + logical
                        + "（可用：" + join(AVAILABLE.keySet()) + "）");
            }
            if (target.isEmpty()) {
                throw new IllegalArgumentException("字段映射缺目标列名：" + item);
            }
            columns.add(new Column(logical, target, field.kind, field.getter));
        }
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("字段映射为空");
        }
        return new SchemaMapping(columns);
    }

    /** 目标列名（按配置顺序）——JDBC 的 insert 列表用它。 */
    public List<String> targets() {
        List<String> names = new ArrayList<String>(columns.size());
        for (Column column : columns) {
            names.add(column.target());
        }
        return names;
    }

    public List<Column> columns() {
        return columns;
    }

    /** 按配置顺序取出一行的值（JDBC 参数）。 */
    public Object[] values(SampleRecord record) {
        Object[] values = new Object[columns.size()];
        for (int index = 0; index < columns.size(); index++) {
            Column column = columns.get(index);
            Object raw = column.getter().apply(record);
            values[index] = column.kind() == Kind.BOOL ? Boolean.valueOf(Boolean.TRUE.equals(raw)) : raw;
        }
        return values;
    }

    private static String join(Iterable<String> values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) {
                builder.append('/');
            }
            builder.append(value);
        }
        return builder.toString();
    }
}
