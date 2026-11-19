package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;


/**
 * 定长文件输出端（见 docs/12）：按列布局序列化为定长字节行；宽度按目标编码的
 * 「字节数」计算；超宽时在字符边界安全截断。
 *
 * <p>参数：{@code columns}（列列表）、{@code lineSep}（{@code LF}/{@code CRLF}/{@code none}）、
 * {@code header} 与 {@code trailer}（头行/汇总尾行，见 {@link SummaryBlock}）。
 * 头行在 {@code open} 时写出；尾行在 {@code close} 时用累计笔数/合计回填。
 */
public final class FixedFileSink implements Sink {

    private FixedLayout layout;
    private SummaryBlock header;
    private SummaryBlock trailer;
    private Aggregates aggregates;
    private Charset charset;
    private OutputStream out;
    private byte[] lineSep;
    private Path target;
    private boolean closed;

    @Override
    public String type() {
        return "fixed-file";
    }

    @Override
    public void open(SinkContext ctx) {
        charset = ctx.encoding();
        layout = FixedLayout.fromOptions(ctx.options());
        header = block(ctx.options().get("header"));
        trailer = block(ctx.options().get("trailer"));
        aggregates = new Aggregates(trailer == null ? Set.of() : trailer.sumTargets());
        lineSep = lineSep(ctx.options().get("lineSep"));
        requireBlockFits(header, "header");
        requireBlockFits(trailer, "trailer");

        Path target = ctx.target();
        this.target = target;
        try {
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            out = new BufferedOutputStream(Files.newOutputStream(target));
        } catch (IOException e) {
            throw new UncheckedIOException("无法创建定长输出文件：" + target, e);
        }
        if (header != null) {
            writeLine(header.render(0L, Map.of(), charset, layout.width()));
        }
    }

    /**
     * 头/尾行不得比正文宽——**仅当未开 {@code ownWidth}**。
     *
     * <p>不开 {@code ownWidth} 时头/尾一律渲染成正文行宽（见 {@link SummaryBlock#render}），
     * 「比正文窄」补空格即可；「比正文宽」没法补：硬截断会静默砍掉合计数字，
     * 因此在 open 期就报错，别等到写文件失败或更糟的静默截断。
     *
     * <p>{@code ownWidth: true} 是 docs/12 §5.1 的多段布局开关：头/尾与正文
     * 各按各的行宽输出（如 9 字节头 + 46 字节明细 + 20 字节尾），
     * 由记录类型码区分，此时宽度不一致是**声明过的合法形态**，不再拦。
     */
    private void requireBlockFits(SummaryBlock block, String name) {
        if (block == null || block.ownWidth()) {
            return;
        }
        if (block.width() > layout.width()) {
            throw new IllegalArgumentException("定长输出 " + name + " 行宽 " + block.width()
                    + " 字节，超出正文行宽 " + layout.width() + " 字节："
                    + "同一定长文件各行宽度必须一致（请调宽正文 columns，或收窄 " + name + " 列；"
                    + "若这是刻意的多段布局，请给 " + name + " 加 ownWidth: true，见 docs/12 §5.1）");
        }
    }

    @Override
    public void write(RowData row) {
        aggregates.accept(row);
        writeLine(layout.encode(row, charset));
    }

    @Override
    public void flush() {
        try {
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException("刷盘失败", e);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            if (trailer != null) {
                writeLine(trailer.render(aggregates.count(), aggregates.sums(), charset, layout.width()));
            }
            out.close();
        } catch (IOException e) {
            throw new UncheckedIOException("关闭定长文件失败", e);
        }
    }

    @Override
    public java.util.List<Path> artifacts() {
        return target == null ? java.util.List.of() : java.util.List.of(target);
    }

    private void writeLine(byte[] line) {
        try {
            out.write(line);
            if (lineSep.length > 0) {
                out.write(lineSep);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("写定长文件失败", e);
        }
    }

    private static SummaryBlock block(Object option) {
        if (option == null) {
            return null;
        }
        if (option instanceof Map<?, ?> m) {
            @SuppressWarnings("unchecked")
            Map<String, Object> typed = (Map<String, Object>) m;
            return SummaryBlock.parse(typed);
        }
        throw new IllegalArgumentException("header/trailer 必须是 Map：" + option);
    }

    private static byte[] lineSep(Object option) {
        String v = option == null ? "LF" : String.valueOf(option);
        return switch (v.toUpperCase()) {
            case "CRLF" -> new byte[] {'\r', '\n'};
            case "NONE", "无" -> new byte[0];
            default -> new byte[] {'\n'};
        };
    }
}
