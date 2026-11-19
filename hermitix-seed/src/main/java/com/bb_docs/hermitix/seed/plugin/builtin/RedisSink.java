package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Redis 输出端（docs/31 #26、docs/32 MDU-13）：把每行写成一个 Redis 结构。
 *
 * <p>参数：{@code host}/{@code port}（默认 localhost:6379）、{@code keyPrefix}
 * （键前缀，默认实体名）、{@code mode}：{@code hash}(默认，每行一个 hash：
 * {@code <prefix>:<行号>} HSET 字段名=值) 或 {@code list}（每行一条 LPUSH 的
 * JSON 文本）、{@code key}（hash 模式下用哪个字段做行标识，默认行号）、
 * {@code ttl}（可选，秒）。
 *
 * <p>**零第三方依赖**：用 JDK 原生 Socket 手写 RESP 协议（命令拼装 + 应答解析），
 * 不走 Jedis/Lettuce——「投递类」依赖一个都不进 shaded jar（docs/32 决策 5 的
 * 对称落地：Kafka 反射、Redis 原生实现）。代价是协议层要自己解析，
 * 收益是**离线可构建、无版本冲突、行为可预期**。
 *
 * <p>一致性：行号键（非随机）+ 字段顺序即脚本声明顺序，同种子重跑写出同样的
 * 键值集合（Redis 自身不保证历史，但内容层可对账）。
 */
public final class RedisSink implements Sink {

    private String host = "localhost";
    private int port = 6379;
    private String keyPrefix;
    private boolean listMode;
    private String keyField;
    private Long ttl;
    private Socket socket;
    private BufferedWriter out;
    private BufferedReader in;
    private int commands;

    @Override
    public String type() {
        return "redis";
    }

    @Override
    public void open(SinkContext ctx) {
        Map<String, Object> options = ctx.options();
        host = options.get("host") == null ? "localhost"
                : String.valueOf(options.get("host"));
        port = options.get("port") == null ? 6379
                : Integer.parseInt(String.valueOf(options.get("port")).trim());
        keyField = text(options.get("key"));
        listMode = "list".equalsIgnoreCase(
                options.get("mode") == null ? "hash" : String.valueOf(options.get("mode")));
        if (options.get("ttl") != null) {
            ttl = Long.parseLong(String.valueOf(options.get("ttl")).trim());
        }
        // 键前缀默认取目标文件名去扩展名（每实体一套键，互不遮挡）
        Path target = ctx.target();
        String base = target.getFileName().toString();
        int dot = base.lastIndexOf('.');
        keyPrefix = options.get("keyPrefix") == null
                ? (dot > 0 ? base.substring(0, dot) : base)
                : String.valueOf(options.get("keyPrefix"));

        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setSoTimeout(10_000);
            out = new BufferedWriter(new OutputStreamWriter(
                    socket.getOutputStream(), StandardCharsets.UTF_8));
            in = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("无法连接 Redis（" + host + ":" + port
                    + "）：" + e.getMessage() + "——确认实例可达、无防火墙拦截");
        }
    }

    @Override
    public void write(RowData row) {
        String id = keyField != null ? valueOf(row, keyField)
                : Long.toString(row.rowIndex());
        if (listMode) {
            execute("LPUSH", keyPrefix, json(row));
            if (ttl != null) {
                execute("EXPIRE", keyPrefix, Long.toString(ttl));
            }
        } else {
            String key = keyPrefix + ":" + id;
            for (RowData.NamedValue nv : row.values()) {
                execute("HSET", key, nv.name(), nv.value() == null || nv.value().asText() == null
                        ? "" : nv.value().asText());
            }
            if (ttl != null) {
                execute("EXPIRE", key, Long.toString(ttl));
            }
        }
    }

    @Override
    public void flush() {
        // RESP 请求-应答同步模型：每条命令已即时读应答，无需额外刷盘
    }

    @Override
    public void close() {
        if (socket == null) {
            return;
        }
        try {
            socket.close();
        } catch (IOException ignored) {
            // 关闭失败不影响已确认写入（命令均已同步读应答）
        } finally {
            socket = null;
        }
    }

    @Override
    public List<Path> artifacts() {
        return List.of();
    }

    /** 发一条命令并同步读应答；非 +OK/:n 视为失败（投递数据宁可报错不可丢）。 */
    private void execute(String... args) {
        try {
            out.write(resp(args));
            out.flush();
            String reply = in.readLine();
            if (reply == null) {
                throw new IllegalStateException("Redis 连接已关闭（host=" + host + ":" + port + "）");
            }
            if (reply.startsWith("-")) {
                throw new IllegalStateException("Redis 命令 " + args[0] + " 失败：" + reply);
            }
            commands++;
        } catch (IOException e) {
            throw new IllegalStateException("Redis 读写失败（" + host + ":" + port + "）："
                    + e.getMessage(), e);
        }
    }

    /** RESP 数组命令拼装：*N\r\n$len\r\narg\r\n… */
    private static String resp(String... args) {
        StringBuilder sb = new StringBuilder();
        sb.append('*').append(args.length).append("\r\n");
        for (String a : args) {
            byte[] bytes = a.getBytes(StandardCharsets.UTF_8);
            sb.append('$').append(bytes.length).append("\r\n");
            sb.append(a).append("\r\n");
        }
        return sb.toString();
    }

    private static String json(RowData row) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (RowData.NamedValue nv : row.values()) {
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append(quote(nv.name())).append(": ").append(quote(
                    nv.value() == null || nv.value().asText() == null
                            ? "" : nv.value().asText()));
        }
        return sb.append('}').toString();
    }

    private static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append((char) 92).append('"');
                case (char) 92 -> sb.append((char) 92).append((char) 92);
                case (char) 10 -> sb.append((char) 92).append('n');
                case (char) 13 -> sb.append((char) 92).append('r');
                case (char) 9 -> sb.append((char) 92).append('t');
                default -> {
                    if (c < 0x20) {
                        sb.append((char) 92).append('u')
                                .append(String.format("%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    private static String valueOf(RowData row, String field) {
        Value value = row.value(field);
        return value == null || value.asText() == null ? "" : value.asText();
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
