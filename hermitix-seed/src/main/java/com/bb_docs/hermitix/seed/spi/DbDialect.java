package com.bb_docs.hermitix.seed.spi;

import com.bb_docs.hermitix.seed.spi.model.FieldType;

/**
 * 数据库方言插件（见 docs/16 §9）：把各库的差异收敛到这里，避免内核里到处 {@code if (mysql)}。
 *
 * <p>内置方言与第三方方言走同一接口；缺省实现给出「多数库都成立」的行为。
 */
public interface DbDialect {

    /** 方言名，如 {@code "mysql"} / {@code "oracle"} / {@code "dm"}。 */
    String name();

    /** 驱动类名；返回 {@code null} 表示由 JDBC 自行解析。 */
    default String driverClass() {
        return null;
    }

    /** JDBC URL 前缀，用于自动识别方言，如 {@code "jdbc:mysql:"}。 */
    default String urlPrefix() {
        return null;
    }

    /**
     * 标识符处理（见 docs/16 §12）。
     *
     * <p>默认做**字符校验**后原样返回。Oracle / 达梦 这类把未加引号标识符**折叠为大写**
     * 的库会覆写为大写处理；已经带引号的标识符一律原样保留（那是用户显式要求区分大小写）。
     *
     * <p>为什么校验：表名/列名最终是**拼进 SQL 文本**的（不是绑定参数），
     * 标识符里出现 {@code ;}、空格、未成对引号会让整句 SQL 的结构被改写。
     * 各行 JDBC 通常拒绝单语句内多语句，所以实际后果多半是「插入失败」而非注入成功——
     * 但这里把它收敛成一个明确的参数错误，比让脏值流到数据库再报一句语法错误要好定位。
     */
    default String identifier(String name) {
        if (name == null || name.isEmpty()) {
            return name;
        }
        char first = name.charAt(0);
        if (first == '"' || first == '`' || first == '[') {
            char close = switch (first) {
                case '"' -> '"';
                case '`' -> '`';
                default -> ']';
            };
            if (name.length() < 2 || name.charAt(name.length() - 1) != close) {
                throw new IllegalArgumentException("标识符引用未闭合：" + name);
            }
            return name;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#' || c == '.')) {
                throw new IllegalArgumentException(
                        "标识符只允许字母、数字与 _ $ # . ，当前值：" + name);
            }
        }
        return name;
    }

    /** 清表语句。 */
    default String truncateSql(String table) {
        return "TRUNCATE TABLE " + table;
    }

    /** truncate 是否可回滚——Oracle / 达梦 下 DDL 隐式提交，**不可回滚**（见 docs/16 §5）。 */
    default boolean supportsTruncateRollback() {
        return true;
    }

    /**
     * 内部字段类型 → 数据库列类型（见 docs/16 §3）。
     *
     * <p>只覆盖建表这一种用途；写库走的是 JDBC 参数绑定（{@code setLong} 等），
     * 与本方法无关。返回 {@code null} 表示该方言不建此类列，调用方应报错而非静默降级。
     */
    default String columnType(FieldType type, Integer precision, Integer scale) {
        return switch (type) {
            case STRING -> "VARCHAR" + range(precision, 255);
            case INT -> "BIGINT";
            case DECIMAL -> precision == null && scale == null
                    ? "DECIMAL"
                    : "DECIMAL(" + (precision == null ? 38 : precision)
                        + (scale == null ? "" : "," + scale) + ")";
            case DATE -> "DATE";
            case DATETIME -> "TIMESTAMP";
            case BOOLEAN -> "BOOLEAN";
            case BINARY -> "VARBINARY" + range(precision, 255);
            case JSON -> "VARCHAR" + range(precision, 4000);
        };
    }

    private static String range(Integer value, int fallback) {
        return "(" + (value == null ? fallback : value) + ")";
    }
}
