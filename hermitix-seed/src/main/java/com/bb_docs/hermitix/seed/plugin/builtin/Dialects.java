package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.DbDialect;

import java.util.List;
import java.util.Locale;

/**
 * 内置数据库方言与查找（见 docs/16 §9）。
 *
 * <p>方言名：{@code mysql} / {@code postgresql} / {@code oracle} / {@code dm} / {@code h2}；
 * 未匹配到时用「缺省方言」（多数库都成立的行为）。
 */
public final class Dialects {

    private Dialects() {
    }

    /** MySQL / MariaDB：标识符大小写不敏感，原样即可。 */
    public static final class MySql implements DbDialect {
        @Override
        public String name() {
            return "mysql";
        }

        @Override
        public String driverClass() {
            return "com.mysql.cj.jdbc.Driver";
        }

        @Override
        public String urlPrefix() {
            return "jdbc:mysql:";
        }
    }

    public static final class Postgres implements DbDialect {
        @Override
        public String name() {
            return "postgresql";
        }

        @Override
        public String driverClass() {
            return "org.postgresql.Driver";
        }

        @Override
        public String urlPrefix() {
            return "jdbc:postgresql:";
        }
    }

    /** Oracle：未加引号的标识符折叠为大写；truncate 不可回滚。 */
    public static final class Oracle implements DbDialect {
        @Override
        public String name() {
            return "oracle";
        }

        @Override
        public String driverClass() {
            return "oracle.jdbc.OracleDriver";
        }

        @Override
        public String urlPrefix() {
            return "jdbc:oracle:";
        }

        @Override
        public String identifier(String name) {
            return upperUnlessQuoted(name);
        }

        /** Oracle 无原生 BOOLEAN，用 NUMBER(1)；字符串上限 4000 字节。 */
        @Override
        public String columnType(com.bb_docs.hermitix.seed.spi.model.FieldType type,
                                 Integer precision, Integer scale) {
            return switch (type) {
                case STRING -> "VARCHAR2" + len(precision, 255);
                case INT -> "NUMBER(19)";
                case DECIMAL -> precision == null && scale == null
                        ? "NUMBER"
                        : "NUMBER(" + (precision == null ? 38 : precision)
                            + (scale == null ? "" : "," + scale) + ")";
                case DATE -> "DATE";
                case DATETIME -> "TIMESTAMP";
                case BOOLEAN -> "NUMBER(1)";
                case BINARY -> "BLOB";
                case JSON -> "CLOB";
            };
        }

        @Override
        public boolean supportsTruncateRollback() {
            return false;
        }
    }

    /** 达梦：标识符折叠规则与 Oracle 相同，truncate 同样不可回滚。 */
    public static final class Dm implements DbDialect {
        @Override
        public String name() {
            return "dm";
        }

        @Override
        public String driverClass() {
            return "dm.jdbc.driver.DmDriver";
        }

        @Override
        public String urlPrefix() {
            return "jdbc:dm:";
        }

        @Override
        public String identifier(String name) {
            return upperUnlessQuoted(name);
        }

        /** 达梦的类型命名与 Oracle 一致（VARCHAR2 / NUMBER / 无原生 BOOLEAN）。 */
        @Override
        public String columnType(com.bb_docs.hermitix.seed.spi.model.FieldType type,
                                 Integer precision, Integer scale) {
            return new Oracle().columnType(type, precision, scale);
        }

        @Override
        public boolean supportsTruncateRollback() {
            return false;
        }
    }

    /** H2：主要供测试使用。 */
    public static final class H2 implements DbDialect {
        @Override
        public String name() {
            return "h2";
        }

        @Override
        public String driverClass() {
            return "org.h2.Driver";
        }

        @Override
        public String urlPrefix() {
            return "jdbc:h2:";
        }
    }

    /** 缺省方言：不做任何特殊处理。 */
    public static final class Ansi implements DbDialect {
        @Override
        public String name() {
            return "ansi";
        }
    }

    private static final List<DbDialect> BUILTIN =
            List.of(new MySql(), new Postgres(), new Oracle(), new Dm(), new H2());

    /** 按方言名查找；空名返回缺省方言，未知名报错（附内置清单）。 */
    public static DbDialect byName(String name) {
        if (name == null || name.isBlank()) {
            return new Ansi();
        }
        for (DbDialect dialect : BUILTIN) {
            if (dialect.name().equalsIgnoreCase(name.trim())) {
                return dialect;
            }
        }
        throw new IllegalArgumentException("未知数据库方言：" + name + "（内置：" + names() + "）");
    }

    /** 按 JDBC URL 前缀自动识别；识别不出时用缺省方言。 */
    public static DbDialect fromUrl(String url) {
        if (url != null) {
            for (DbDialect dialect : BUILTIN) {
                if (dialect.urlPrefix() != null && url.startsWith(dialect.urlPrefix())) {
                    return dialect;
                }
            }
        }
        return new Ansi();
    }

    public static List<String> names() {
        return BUILTIN.stream().map(DbDialect::name).toList();
    }

    /**
     * 未加引号的标识符折叠为大写；已显式引用（加引号/反引号/方括号）的保持原样。
     *
     * <p>字符校验复用 {@link DbDialect#identifier} 的默认实现，避免两处规则漂移。
     */
    static String upperUnlessQuoted(String name) {
        new Checker().identifier(name);   // 复用校验，非法即抛
        if (name == null || name.isEmpty()) {
            return name;
        }
        char first = name.charAt(0);
        if (first == '"' || first == '`' || first == '[') {
            return name;
        }
        return name.toUpperCase(Locale.ROOT);
    }

    /** 列长度/精度：没给就用 {@code fallback}。 */
    private static String len(Integer value, int fallback) {
        return "(" + (value == null ? fallback : value) + ")";
    }

    /** 只为拿到 {@link DbDialect#identifier} 的默认实现（静态上下文无法直接 super）。 */
    private record Checker() implements DbDialect {
        @Override
        public String name() {
            return "checker";
        }
    }
}
