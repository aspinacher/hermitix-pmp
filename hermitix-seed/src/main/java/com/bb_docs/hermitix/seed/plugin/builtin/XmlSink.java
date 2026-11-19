package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * XML 报文输出端（docs/31 #11、docs/32 MDU-3）：流式逐行写出。
 *
 * <p>参数：{@code root}（根元素，默认 {@code data}）、{@code record}（记录元素，
 * 默认 {@code record}）、{@code fields}（参与输出的字段名列表，默认**全部**字段）、
 * {@code declaration}（是否写 {@code <?xml … encoding=…?>} 头，默认**是**）。
 * 编码取输出编码（工作区 {@code encoding} 约定），并如实写进声明头。
 *
 * <p>结构模板形式的第一个实例：值转义与 {@code PlaceholderTemplate} 同一思路——
 * 只转义**数据值**（{@code & < >}），结构与字段名不转义但做 XML 名校验
 * （字段名会成为元素名，非法名会让下游解析器整体报错，必须早说清）。
 * 空值输出空元素而不是字符串 "null"——那会把「没值」伪装成一个值。
 */
public final class XmlSink implements Sink {

    private BufferedWriter writer;
    private Path target;
    private String root = "data";
    private String record = "record";
    private boolean declaration = true;
    private List<String> fields = List.of();
    private String lineSep = String.valueOf((char) 10);
    private boolean closed;

    @Override
    public String type() {
        return "xml";
    }

    @Override
    public void open(SinkContext ctx) {
        Object rootOpt = ctx.options().get("root");
        Object recordOpt = ctx.options().get("record");
        if (rootOpt != null) {
            root = String.valueOf(rootOpt);
        }
        if (recordOpt != null) {
            record = String.valueOf(recordOpt);
        }
        declaration = ctx.options().get("declaration") == null
                || Boolean.parseBoolean(String.valueOf(ctx.options().get("declaration")));
        // 行分隔默认 LF（与定长输出端一致，跨平台逐字节可复现）；分隔符按字符码构造，
        // 避免 "\r" 字面量在生成/替换环节被静默吞掉（CLAUDE.md 坑 14 同款）。
        lineSep = switch (String.valueOf(ctx.options().getOrDefault("lineSep", "LF"))) {
            case "CRLF" -> String.valueOf((char) 13) + (char) 10;
            case "none" -> "";
            default -> String.valueOf((char) 10);
        };
        if (ctx.options().get("fields") instanceof List<?> list) {
            fields = list.stream().map(String::valueOf).toList();
        }
        requireXmlName(root, "root");
        requireXmlName(record, "record");
        for (String field : fields) {
            requireXmlName(field, "fields 里的字段名");
        }

        target = ctx.target();
        try {
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            writer = Files.newBufferedWriter(target, ctx.encoding());
            if (declaration) {
                writeLine("<?xml version=\"1.0\" encoding=\"" + ctx.encoding().name() + "\"?>");
            }
            writeLine('<' + root + '>');
        } catch (IOException e) {
            throw new UncheckedIOException("无法创建 XML 输出文件：" + target, e);
        }
    }

    @Override
    public void write(RowData row) {
        List<RowData.NamedValue> values = row.values();
        Set<String> present = new LinkedHashSet<>();
        for (RowData.NamedValue nv : values) {
            present.add(nv.name());
        }
        List<RowData.NamedValue> selected = fields.isEmpty() ? values
                : values.stream().filter(nv -> fields.contains(nv.name())).toList();
        if (!fields.isEmpty()) {
            for (String field : fields) {
                if (!present.contains(field)) {
                    throw new IllegalArgumentException(
                            "XML 输出的 fields 引用了本行不存在的字段：" + field
                                    + "（本行字段：" + present + "）");
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("  <").append(record).append('>');
        for (RowData.NamedValue nv : selected) {
            String name = nv.name();
            requireXmlName(name, "字段名");
            sb.append('<').append(name).append('>')
                    .append(nv.value() == null ? "" : escape(nv.value().asText()))
                    .append("</").append(name).append('>');
        }
        sb.append("</").append(record).append('>');
        writeLine(sb.toString());
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            if (writer != null) {
                writeLine("</" + root + '>');
                writer.close();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "关闭 XML 文件失败（" + CsvSink.describe(e) + "）：" + target, e);
        }
    }

    @Override
    public List<Path> artifacts() {
        return target == null ? List.of() : List.of(target);
    }

    private void writeLine(String line) {
        try {
            writer.write(line);
            if (!lineSep.isEmpty()) {
                writer.write(lineSep);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "写 XML 文件失败（" + CsvSink.describe(e) + "）：" + target, e);
        }
    }

    /**
     * 文本内容转义：只处理文本节点必须转义的三件。
     *
     * <p>实体串用**字符码**拼（38 = '&'）：这个方法的字面内容本身就是要写
     * 「转义 & 的写法」，直接写字符串字面量曾在生成时被静默吞掉——
     * 实体变成了恒等替换（CLAUDE.md 坑 14：字符层面损坏按 codepoint 看）。
     * 按码拼接，此类损坏不再可能。
     */
    private static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append((char) 38).append("amp;");
                case '<' -> sb.append((char) 38).append("lt;");
                case '>' -> sb.append((char) 38).append("gt;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 字段名/元素名校验：会成为 XML 元素名，含空白或尖括号会让下游解析器
     * 整体报错——那要在**产出之前**用一句人话说清，而不是让用户拿解析器报错
     * 回来猜哪一列坏了。
     */
    private static void requireXmlName(String name, String what) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException(what + "不能为空（XML 元素名）");
        }
        if (name.chars().anyMatch(c -> Character.isWhitespace(c) || "<>&\"'".indexOf(c) >= 0)) {
            throw new IllegalArgumentException(what + "含 XML 元素名不允许的字符：" + name
                    + "（空白与 < > " + (char) 38 + " \" ' 不得出现在元素名里）");
        }
    }
}
