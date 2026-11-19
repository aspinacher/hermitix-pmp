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
 * 分隔文件输出端（CSV/TSV）：流式逐行写出。
 * 参数：{@code delimiter}（默认逗号）、{@code header}（是否写表头，默认**否**）。
 */
public final class CsvSink implements Sink {

    private static final char QUOTE = '"';

    private BufferedWriter writer;
    private String delimiter = ",";
    private Path target;
    private boolean withHeader;
    private boolean headerWritten;
    private boolean closed;

    @Override
    public String type() {
        return "csv";
    }

    @Override
    public void open(SinkContext ctx) {
        delimiter = String.valueOf(ctx.options().getOrDefault("delimiter", ","));
        // 默认**不**写表头：与 CSV 输出端既有行为一致，避免悄悄改变已有产物的形态。
        // （定长输出端的 header 默认 true，这里刻意相反。）
        withHeader = Boolean.parseBoolean(String.valueOf(ctx.options().get("header")));
        Path target = ctx.target();
        this.target = target;
        try {
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            writer = Files.newBufferedWriter(target, ctx.encoding());
        } catch (IOException e) {
            throw new UncheckedIOException("无法创建输出文件：" + target, e);
        }
    }

    @Override
    public void write(RowData row) {
        // 表头取首行字段名，同样走转义（字段名可能含分隔符）
        if (withHeader && !headerWritten) {
            headerWritten = true;
            writeLine(row.values().stream().map(RowData.NamedValue::name).toList());
        }
        writeLine(row.values().stream()
                .map(nv -> nv.value() == null ? "" : nv.value().asText()).toList());
    }

    /** 写一行：逐格转义后用分隔符拼接。 */
    private void writeLine(List<String> cells) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (String cell : cells) {
            if (!first) {
                sb.append(delimiter);
            }
            first = false;
            sb.append(escape(cell));
        }
        try {
            writer.write(sb.toString());
            writer.newLine();
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "写分隔文件失败（" + describe(e) + "）：" + target, e);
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
                writer.close();
            }
        } catch (IOException e) {
            // 兜不住编码时 close 也会抛：字符装不进目标编码（如 GBK 写 emoji）。
            // 只说"关闭失败"等于把病因埋了——用户会以为是磁盘/句柄问题，
            // 而真因是某个字符在这套编码里没有映射。
            throw new UncheckedIOException(
                    "关闭分隔文件失败（" + describe(e) + "）：" + target, e);
        }
    }

    /**
     * 把 IO 异常翻成中文可定位说明；{@code UnmappableCharacterException} 要点明
     * 「目标编码装不下某个字符」，那是用户唯一能据此行动的信息——
     * 只说"写入/关闭失败」会让人以为是磁盘或句柄问题。
     *
     * <p>包内可见：XmlSink 等文件型输出端复用同一份翻译（判据一份，不各自漂移）。
     */
    static String describe(IOException e) {
        if (e instanceof java.nio.charset.UnmappableCharacterException) {
            return "有字符无法用当前输出编码表示（请调整数据或更换 encoding）";
        }
        if (e instanceof java.nio.charset.CharacterCodingException c) {
            return "字符编码问题：" + c.getMessage();
        }
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    @Override
    public java.util.List<Path> artifacts() {
        return target == null ? java.util.List.of() : java.util.List.of(target);
    }

    /** 单元格内容含分隔符/引号/换行时必须整体加引号，并把内部引号写成一对。 */
    private String escape(String s) {
        if (s == null) {
            return "";
        }
        boolean needsQuotes = s.contains(delimiter) || s.indexOf('"') >= 0
                || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0;
        if (!needsQuotes) {
            return s;
        }
        return QUOTE + s.replace("\"", "\"\"") + QUOTE;
    }
}
