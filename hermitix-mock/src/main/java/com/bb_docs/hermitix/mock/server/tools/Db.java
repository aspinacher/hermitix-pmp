package com.bb_docs.hermitix.mock.server.tools;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据库句柄（一个 JDBC URL 一个实例，由 {@link DbFactory} 提供）：
 * 参数化查询/更新，结果以 {@code List<Map<String,Object>>} 返回（Groovy 直接取字段）。
 *
 * <p>**只用 PreparedStatement**（占位符 {@code ?}）——不做字符串拼 SQL，
 * 避免脚本把外部输入拼进 SQL（既安全又免转义）。
 */
public final class Db {

    private final DataSource dataSource;

    Db(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /** 查询：返回全部行，每行一个保持列序的 Map。 */
    public List<Map<String, Object>> query(String sql, Object... args) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                return readRows(rs);
            }
        } catch (Exception e) {
            throw new IllegalStateException("数据库查询失败: " + e.getMessage() + " | SQL=" + sql, e);
        }
    }

    /** 查询首行；无结果返回 null。 */
    public Map<String, Object> queryOne(String sql, Object... args) {
        List<Map<String, Object>> rows = query(sql, args);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 查询单个值（首行首列）；无结果返回 null。 */
    public Object queryValue(String sql, Object... args) {
        Map<String, Object> row = queryOne(sql, args);
        if (row == null || row.isEmpty()) {
            return null;
        }
        return row.values().iterator().next();
    }

    /** 更新（INSERT/UPDATE/DELETE）：返回受影响行数。 */
    public int update(String sql, Object... args) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, args);
            return ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("数据库更新失败: " + e.getMessage() + " | SQL=" + sql, e);
        }
    }

    /** 执行任意语句（DDL 等），忽略返回值。 */
    public void execute(String sql) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.execute();
        } catch (Exception e) {
            throw new IllegalStateException("数据库执行失败: " + e.getMessage() + " | SQL=" + sql, e);
        }
    }

    /** 批量更新（同一 SQL、多组参数）——造数据/批量落库用。 */
    public int[] batchUpdate(String sql, List<Object[]> argsList) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Object[] args : argsList) {
                bind(ps, args);
                ps.addBatch();
            }
            return ps.executeBatch();
        } catch (Exception e) {
            throw new IllegalStateException("数据库批量更新失败: " + e.getMessage() + " | SQL=" + sql, e);
        }
    }

    /** 连接可用性探测（排障用）。 */
    public boolean ping() {
        try (Connection conn = dataSource.getConnection()) {
            return conn.isValid(3);
        } catch (Exception e) {
            return false;
        }
    }

    private static void bind(PreparedStatement ps, Object[] args) throws Exception {
        if (args == null) {
            return;
        }
        for (int i = 0; i < args.length; i++) {
            ps.setObject(i + 1, args[i]);
        }
    }

    /**
     * 读结果集为行表。**列名统一转小写**：H2 会把未加引号的标识符转大写（{@code acct} →
     * {@code ACCT}），MySQL/SQLite 按书写原样返回——不归一的话，同一脚本换个库就取不到字段。
     */
    private static List<Map<String, Object>> readRows(ResultSet rs) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        ResultSetMetaData meta = rs.getMetaData();
        int cols = meta.getColumnCount();
        while (rs.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= cols; i++) {
                row.put(meta.getColumnLabel(i).toLowerCase(java.util.Locale.ROOT), rs.getObject(i));
            }
            rows.add(row);
        }
        return rows;
    }
}
