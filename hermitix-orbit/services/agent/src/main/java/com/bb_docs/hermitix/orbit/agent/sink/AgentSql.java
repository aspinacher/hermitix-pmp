package com.bb_docs.hermitix.orbit.agent.sink;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 压测执行机的**命名 SQL 目录**：与内核 / 各插件同一套约定（`db/sql/*.sql`，`-- name: <key>` 起一条语句），
 * 使执行机同样「**源码不含 SQL 字面量**」——换语言重写时 SQL 是一份可移植资源，不必从代码里挖。
 *
 * <p>执行机是**独立部署模块**（不依赖内核），故自带一份最小实现，不引内核的 {@code SqlCatalog}；
 * 本类会被 JMeter 插件那侧复用，那侧按 **Java 8** 编译，故这里**只用 Java 8 可用的 API**。</p>
 */
final class AgentSql {

    private static final Map<String, String> STATEMENTS = new LinkedHashMap<String, String>();

    static {
        load("db/sql/agent.sql");
    }

    private AgentSql() {
    }

    /**
     * 载入一段目录文本（`-- name: <key>` 起一条，直到下一条或文件尾）。
     *
     * @param resource classpath 资源路径
     */
    private static void load(String resource) {
        InputStream in = AgentSql.class.getClassLoader().getResourceAsStream(resource);
        if (in == null) {
            throw new IllegalStateException("缺少 SQL 目录：" + resource);
        }
        try {
            String key = null;
            StringBuilder body = new StringBuilder();
            for (String line : readAll(in).split("\r?\n", -1)) {
                String trimmed = line.trim();
                if (trimmed.startsWith("-- name:")) {
                    put(key, body);
                    key = trimmed.substring("-- name:".length()).trim();
                    body.setLength(0);
                } else if (trimmed.startsWith("--")) {
                    // 目录注释行（如分区标题）一律跳过，不进语句体
                    continue;
                } else if (key != null) {
                    body.append(line).append('\n');
                }
            }
            put(key, body);
        } catch (IOException error) {
            throw new IllegalStateException("读取 SQL 目录失败：" + resource, error);
        } finally {
            close(in);
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void close(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
            // 关闭输入流失败无碍后续
        }
    }

    /** 登记一条语句：**保留语句内空白**（模板里的 `%s` 由使用方填），只去掉尾部换行。 */
    private static void put(String key, StringBuilder body) {
        if (key == null) {
            return;
        }
        String statement = body.toString();
        int end = statement.length();
        while (end > 0 && (statement.charAt(end - 1) == '\n' || statement.charAt(end - 1) == '\r')) {
            end--;
        }
        statement = statement.substring(0, end);
        if (statement.isEmpty()) {
            throw new IllegalStateException("SQL 目录里 key「" + key + "」没有语句");
        }
        if (STATEMENTS.put(key, statement) != null) {
            throw new IllegalStateException("SQL key 重复：" + key);
        }
    }

    /** 按 key 取语句模板（含 `%s` 占位，交由 {@link String#format} 填动态标识符）；未登记即报错。 */
    static String sql(String key) {
        String statement = STATEMENTS.get(key);
        if (statement == null) {
            throw new IllegalStateException("SQL 未登记：" + key);
        }
        return statement;
    }
}
