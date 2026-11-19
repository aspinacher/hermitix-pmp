package com.bb_docs.hermitix.seed.infer;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 数据库表结构反推（见 docs/03 §4.5）：直接读 JDBC 元数据——列名、类型、长度、可空、
 * 主键与外键。精度高于任何基于文件的反推（后者的类型靠猜，这里由数据库直给）。
 */
public final class DbInferrer {

    public record Inference(List<TableColumn> columns, String primaryKey,
                            List<String> foreignKeys, List<String> notes) {
        public Inference {
            columns = List.copyOf(columns);
            foreignKeys = List.copyOf(foreignKeys);
            notes = List.copyOf(notes);
        }
    }

    private DbInferrer() {
    }

    public static Inference infer(Connection connection, String table) {
        try {
            DatabaseMetaData meta = connection.getMetaData();
            List<ColumnMeta> columns = readColumns(meta, table);
            String primaryKey = joinColumnNames(meta.getPrimaryKeys(null, null, matchedName(meta, table)));

            List<String> foreignKeys = new ArrayList<>();
            try (ResultSet rs = meta.getImportedKeys(null, null, matchedName(meta, table))) {
                while (rs.next()) {
                    foreignKeys.add(rs.getString("FKCOLUMN_NAME") + " → "
                            + rs.getString("PKTABLE_NAME") + "." + rs.getString("PKCOLUMN_NAME"));
                }
            }

            List<String> notes = new ArrayList<>();
            List<TableColumn> result = new ArrayList<>(columns.size());
            for (ColumnMeta column : columns) {
                result.add(profile(column, notes));
            }
            return new Inference(result, primaryKey, foreignKeys, notes);
        } catch (SQLException e) {
            throw new IllegalStateException("读取表结构失败：" + e.getMessage(), e);
        }
    }

    private static TableColumn profile(ColumnMeta column, List<String> notes) {
        String generator;
        String semantic;
        String params = "";
        switch (column.sqlType) {
            case Types.INTEGER, Types.BIGINT, Types.SMALLINT, Types.TINYINT -> {
                generator = "int";
                semantic = "整数";
            }
            case Types.DECIMAL, Types.NUMERIC -> {
                generator = "decimal";
                semantic = "小数";
                params = ", scale: " + Math.max(0, column.scale);
            }
            case Types.DATE -> {
                generator = "date";
                semantic = "日期";
                params = ", format: \"yyyy-MM-dd\"";
            }
            case Types.BOOLEAN, Types.BIT -> {
                generator = "enum";
                semantic = "布尔";
                params = ", values: [\"true\", \"false\"]";
            }
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR -> {
                generator = "str";
                semantic = "文本";
                params = ", minLen: 1, maxLen: " + Math.max(1, column.size);
            }
            default -> {
                generator = "str";
                semantic = column.typeName;
                notes.add("字段 " + column.name + " 的类型 " + column.typeName + " 无专用生成器，暂用 str");
            }
        }
        if (column.nullable) {
            notes.add("字段 " + column.name + " 可为空，如需构造空值可加 nullable 修饰");
        }
        return new TableColumn(column.name, semantic, 0.95, generator, params);
    }

    private static String joinColumnNames(ResultSet rs) throws SQLException {
        StringBuilder sb = new StringBuilder();
        try (rs) {
            while (rs.next()) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(rs.getString("COLUMN_NAME"));
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 表名大小写常与数据库标识符规范不一致，逐个试一遍并返回命中的名字。 */
    private static String matchedName(DatabaseMetaData meta, String table) throws SQLException {
        if (!readColumnsQuietly(meta, table).isEmpty()) {
            return table;
        }
        String upper = table.toUpperCase(Locale.ROOT);
        if (!readColumnsQuietly(meta, upper).isEmpty()) {
            return upper;
        }
        return table;
    }

    private static List<ColumnMeta> readColumns(DatabaseMetaData meta, String table) throws SQLException {
        String name = matchedName(meta, table);
        List<ColumnMeta> columns = readColumnsQuietly(meta, name);
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("表不存在或没有列：" + table);
        }
        return columns;
    }

    private static List<ColumnMeta> readColumnsQuietly(DatabaseMetaData meta, String table) throws SQLException {
        List<ColumnMeta> columns = new ArrayList<>();
        try (ResultSet rs = meta.getColumns(null, null, table, "%")) {
            while (rs.next()) {
                columns.add(new ColumnMeta(
                        rs.getString("COLUMN_NAME"),
                        rs.getInt("DATA_TYPE"),
                        rs.getString("TYPE_NAME"),
                        rs.getInt("COLUMN_SIZE"),
                        rs.getInt("DECIMAL_DIGITS"),
                        rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls));
            }
        }
        return columns;
    }

    private record ColumnMeta(String name, int sqlType, String typeName, int size, int scale,
                              boolean nullable) {
    }
}
