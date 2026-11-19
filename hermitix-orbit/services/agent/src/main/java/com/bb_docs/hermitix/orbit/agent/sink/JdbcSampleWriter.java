package com.bb_docs.hermitix.orbit.agent.sink;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;

/**
 * **MySQL 数据源**：把取样记录批量插入一张**表结构与列名都可配置**的表。
 *
 * <p>列由 {@link SchemaMapping} 给出（`配置顺序即列顺序`），这里按 SQL 目录里的**模板**（{@code agent.jdbc.sampleInsert}）
 * 填出 `insert into <表> (列…) values (?,…)` 并 `addBatch` / `executeBatch`——批量提交，避免逐条往返。
 * 表名与列名在装配时**校验为合法标识符**，防配置把 SQL 拼歪（值一律走 `?` 占位符，天然防注入）。</p>
 *
 * <p>沿用「建表只建不改」的口径：**表要事先存在**（设计依据见 `docs/03_用户手册/05_性能测试.md`，
 * 列口径见本文件与 {@link SchemaMapping} 的 {@link SchemaMapping#DEFAULT_SPEC}），
 * 执行机只写不建——这样表结构完全由使用方掌控。</p>
 */
public final class JdbcSampleWriter implements SampleWriter {

    private final String url;
    private final String username;
    private final String password;
    private final String table;
    private final SchemaMapping mapping;
    private final int batchSize;

    private Connection connection;
    private PreparedStatement statement;
    private int pending;

    public JdbcSampleWriter(String url, String username, String password, String table,
                            SchemaMapping mapping, int batchSize) {
        if (url == null || url.trim().isEmpty()) {
            throw new IllegalArgumentException("MySQL 输出缺连接串（endpoint）");
        }
        this.url = url;
        this.username = username;
        this.password = password;
        this.table = SampleWriter.requireIdentifier(table, "目标表名");
        this.mapping = mapping;
        this.batchSize = batchSize > 0 ? batchSize : 100;
    }

    /** 拼出的 insert 语句（供单测断言；open 之前也可调用）。语句**模板**取自 SQL 目录，动态标识符由 `%s` 填入。 */
    public String insertSql() {
        String columns = String.join(", ", mapping.targets());
        String marks = String.join(", ", Collections.nCopies(mapping.targets().size(), "?"));
        return String.format(AgentSql.sql("agent.jdbc.sampleInsert"), table, columns, marks);
    }

    @Override
    public void open() throws SQLException {
        connection = DriverManager.getConnection(url, username, password);
        connection.setAutoCommit(false);
        statement = connection.prepareStatement(insertSql());
    }

    @Override
    public void write(List<SampleRecord> records) throws SQLException {
        for (SampleRecord record : records) {
            Object[] values = mapping.values(record);
            for (int index = 0; index < values.length; index++) {
                statement.setObject(index + 1, values[index]);
            }
            statement.addBatch();
            if (++pending >= batchSize) {
                flush();
            }
        }
    }

    @Override
    public void flush() throws SQLException {
        if (pending > 0) {
            statement.executeBatch();
            connection.commit();
            pending = 0;
        }
    }

    @Override
    public void close() throws SQLException {
        try {
            flush();
        } finally {
            if (statement != null) {
                statement.close();
            }
            if (connection != null) {
                connection.close();
            }
        }
    }
}
