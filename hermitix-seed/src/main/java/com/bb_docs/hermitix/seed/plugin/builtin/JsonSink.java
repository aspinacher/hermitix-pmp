package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * JSON 报文输出端（docs/31 #12、docs/32 MDU-4）：流式写出，两种形态：
 *
 * <ul>
 *   <li>{@code style: "array"}（默认）——对象数组，一行一个对象（流式且可逐行 diff）：
 *       {@code [\n{"a":"1"},\n{"a":"2"}\n]}；</li>
 *   <li>{@code style: "ndjson"}——NDJSON，每行一个独立对象，大文件可按行消费。</li>
 * </ul>
 *
 * <p>参数：{@code style}、{@code fields}（参与输出的字段，默认**全部**）、
 * {@code lineSep}（默认 LF，与定长/XML 一致，跨平台逐字节可复现）。
 * 值按 JSON 规则转义（引号/反斜杠/控制字符，控制字符走 {@code \\uXXXX}）；
 * 键名同样转义。空值输出 JSON {@code null} 而不是字符串 "null"——
 * 那会把「没值」伪装成一个值。
 */
public final class JsonSink implements Sink {

    private BufferedWriter writer;
    private Path target;
    private boolean ndjson;
    private List<String> fields = List.of();
    private String lineSep = String.valueOf((char) 10);
    private boolean wroteAny;
    private boolean closed;

    @Override
    public String type() {
        return "json";
    }

    @Override
    public void open(SinkContext ctx) {
        ndjson = "ndjson".equalsIgnoreCase(String.valueOf(ctx.options().getOrDefault("style", "array")));
        if (ctx.options().get("fields") instanceof List<?> list) {
            fields = list.stream().map(String::valueOf).toList();
        }
        lineSep = switch (String.valueOf(ctx.options().getOrDefault("lineSep", "LF"))) {
            case "CRLF" -> String.valueOf((char) 13) + (char) 10;
            case "none" -> "";
            default -> String.valueOf((char) 10);
        };
        target = ctx.target();
        try {
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            writer = Files.newBufferedWriter(target, ctx.encoding());
            if (!ndjson) {
                writer.write('[');
                writer.write(lineSep);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("无法创建 JSON 输出文件：" + target, e);
        }
    }

    @Override
    public void write(RowData row) {
        List<RowData.NamedValue> values = row.values();
        List<RowData.NamedValue> selected = fields.isEmpty() ? values
                : values.stream().filter(nv -> fields.contains(nv.name())).toList();
        for (String field : fields) {
            if (values.stream().noneMatch(nv -> nv.name().equals(field))) {
                throw new IllegalArgumentException(
                        "JSON 输出的 fields 引用了本行不存在的字段：" + field
                                + "（本行字段：" + namesOf(values) + "）");
            }
        }

        // 数组形态缩进两格；NDJSON 每行是独立对象，必须紧凑（行首不能有空白）
        StringBuilder sb = new StringBuilder(ndjson ? "{" : "  {");
        boolean first = true;
        for (RowData.NamedValue nv : selected) {
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append(escape(nv.name())).append(": ");
            if (nv.value() == null) {
                sb.append("null");
            } else {
                sb.append(escape(nv.value().asText()));
            }
        }
        sb.append('}');

        try {
            if (!ndjson) {
                // 数组形态：逗号补在**上一行行尾**——先写 ",<LF>" 再写本行对象，
                // 才能得到 ["…"},\n  {…}]；流式写不出「提前知道是最后一行」，
                // 这是唯一既流式又形态标准的顺序
                if (wroteAny) {
                    writer.write(',');
                    writer.write(lineSep);
                }
                writer.write(sb.toString());
            } else {
                writer.write(sb.toString());
                writer.write(lineSep);
            }
            wroteAny = true;
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "写 JSON 文件失败（" + CsvSink.describe(e) + "）：" + target, e);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            if (writer != null) {
                if (!ndjson) {
                    // 上一行对象后面还没有换行（行分隔在下一行的逗号时才写）——
                    // 收尾先补换行再写 "]"，否则最后一行与 "]" 粘在一行
                    if (wroteAny) {
                        writer.write(lineSep);
                    }
                    writer.write(']');
                    writer.write(lineSep);
                }
                writer.close();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "关闭 JSON 文件失败（" + CsvSink.describe(e) + "）：" + target, e);
        }
    }

    @Override
    public List<Path> artifacts() {
        return target == null ? List.of() : List.of(target);
    }

    private static String namesOf(List<RowData.NamedValue> values) {
        StringBuilder sb = new StringBuilder("[");
        for (RowData.NamedValue nv : values) {
            if (sb.length() > 1) {
                sb.append(", ");
            }
            sb.append(nv.name());
        }
        return sb.append(']').toString();
    }

    private void writeLine(String line) {
        try {
            writer.write(line);
            if (!lineSep.isEmpty()) {
                writer.write(lineSep);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "写 JSON 文件失败（" + CsvSink.describe(e) + "）：" + target, e);
        }
    }

    /**
     * JSON 字符串转义（RFC 8259）：引号、反斜杠与控制字符。
     *
     * <p>与 {@link XmlSink#escape} 同一教训：转义产物里的 {@code \\uXXXX} 等序列
     * 一律按字符码拼，不走含反斜杠的字符串字面量——那类字面量在生成/替换环节
     * 会被静默吞掉（CLAUDE.md 坑 14）。
     */
    private static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append((char) 92).append('"');
                case '\\' -> sb.append((char) 92).append((char) 92);
                case (char) 8 -> sb.append((char) 92).append('b');
                case (char) 12 -> sb.append((char) 92).append('f');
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
}
