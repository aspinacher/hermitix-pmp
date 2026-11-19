package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.kernel.NamingVars;
import com.bb_docs.hermitix.seed.kernel.PlaceholderTemplate;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 报文模板输出端（docs/31 #13/#14、docs/32 MDU-7）：站在 {@link PlaceholderTemplate}
 * 之上的「结构模板」形态——**一份模板 + 一种填充时机**。
 *
 * <p>三个区域二选一的来源：脚本内联选项 {@code header}/{@code rows}/{@code footer}
 * （rows 必填），或工作区模板文件 {@code template: "xx.tpl"}——文件里用
 * {@code {header}…{/header}}、{@code {rows}…{/rows}}、{@code {footer}…{/footer}}
 * 区域标记分区（无标记则整文件即行主体）；区域标记之外的残留文本非空即报错
 * （静默丢模板文本比失败恶劣）。
 *
 * <p>行级可用 {@code {值:字段}} 与 {@code {值:字段:%013d}}（数值格式，Locale.ROOT）；
 * footer 额外可用 {@code {汇总:count}}、{@code {汇总:sum:字段}}。运行期占位符
 * （param/date/seq/batch…）由控制节点**预渲染**（RunService），本端只处理
 * 行级与汇总。区域文本原样写出，每个渲染单元后补 {@code lineSep}（默认 LF）。
 * 转义 {@code escape}：{@code none}(默认)/{@code xml}。
 */
public final class TemplateSink implements Sink {

    private static final Pattern SUM_FIELD = Pattern.compile("\\{汇总:sum:([^{}]+)}");
    private static final UnaryOperator<String> IDENTITY = s -> s;
    private static final UnaryOperator<String> XML = s -> s
            .replace(String.valueOf((char) 38), String.valueOf((char) 38) + "amp;")
            .replace("<", String.valueOf((char) 38) + "lt;")
            .replace(">", String.valueOf((char) 38) + "gt;")
            .replace("\"", String.valueOf((char) 38) + "quot;")
            .replace("'", String.valueOf((char) 38) + "apos;");

    private BufferedWriter writer;
    private Path target;
    private String header;
    private String rows;
    private String footer;
    private String lineSep = String.valueOf((char) 10);
    private UnaryOperator<String> escape = IDENTITY;
    private final Map<String, BigDecimal> sums = new HashMap<>();
    private List<String> sumFields = List.of();
    private long count;
    private boolean closed;

    @Override
    public String type() {
        return "template";
    }

    @Override
    public void open(SinkContext ctx) {
        Map<String, Object> options = ctx.options();
        target = ctx.target();
        String templateFile = text(options.get("template"));
        if (templateFile != null) {
            if (options.get("header") != null || options.get("rows") != null
                    || options.get("footer") != null) {
                throw new IllegalArgumentException(
                        "template 与 header/rows/footer 不要同时给出——文件模板用"
                                + " {header}/{rows}/{footer} 区域标记分区");
            }
            Zones zones = readZones(ctx.base(), templateFile);
            header = zones.header();
            rows = zones.rows();
            footer = zones.footer();
        } else {
            header = text(options.get("header"));
            rows = text(options.get("rows"));
            footer = text(options.get("footer"));
        }
        if (rows == null || rows.isBlank()) {
            throw new IllegalArgumentException(
                    "template 输出缺少 rows 参数（每行渲染的模板主体；header/footer 可选）");
        }
        lineSep = switch (String.valueOf(options.getOrDefault("lineSep", "LF"))) {
            case "CRLF" -> String.valueOf((char) 13) + (char) 10;
            case "none" -> "";
            default -> String.valueOf((char) 10);
        };
        escape = "xml".equalsIgnoreCase(String.valueOf(options.getOrDefault("escape", "none")))
                ? XML : IDENTITY;

        // footer 里引用了哪些合计字段，写行时就要累计哪些——解析一次，别每行扫
        if (footer != null) {
            List<String> fields = new ArrayList<>();
            Matcher m = SUM_FIELD.matcher(footer);
            while (m.find()) {
                fields.add(m.group(1).trim());
            }
            sumFields = fields;
        }

        try {
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            writer = Files.newBufferedWriter(target, ctx.encoding());
            if (header != null) {
                // header 无行上下文；{汇总:} 在此不可用（行都没写，合计不存在）
                writeZone(PlaceholderTemplate.renderRow(header, emptyVars(), escape));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("无法创建模板输出文件：" + target, e);
        }
    }

    @Override
    public void write(RowData row) {
        Map<String, String> values = new HashMap<>();
        for (RowData.NamedValue nv : row.values()) {
            values.put(nv.name(), nv.value() == null || nv.value().asText() == null
                    ? "" : nv.value().asText());
        }
        for (String field : sumFields) {
            String raw = values.getOrDefault(field, "");
            try {
                sums.merge(field, new BigDecimal(raw), BigDecimal::add);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "汇总字段 " + field + " 的值不是数字：「" + raw + "」（footer 的 {汇总:sum:"
                                + field + "} 需要数值）");
            }
        }
        count++;
        writeZone(PlaceholderTemplate.renderRow(rows,
                new NamingVars("template", "template", "", "", FIXED_NOW, 0, Map.of(), values),
                escape));
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            if (writer != null) {
                if (footer != null) {
                    writeZone(PlaceholderTemplate.renderFile(footer,
                            new NamingVars("template", "template", "", "", FIXED_NOW, 0,
                                    Map.of(), Map.of()), count, sums, escape));
                }
                writer.close();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "关闭模板输出失败（" + CsvSink.describe(e) + "）：" + target, e);
        }
    }

    @Override
    public List<Path> artifacts() {
        return target == null ? List.of() : List.of(target);
    }

    /**
     * 模板端的冻结时刻：预渲染已把运行期占位符（param/date/batch…）消化掉，
     * 这里再出现时间占位符只可能是模板写法问题——固定值让错误产物可复现、
     * 可对账，比「每次跑出不同时间」好排查得多。
     */
    private static final LocalDateTime FIXED_NOW = LocalDateTime.of(2000, 1, 1, 0, 0);

    private static NamingVars emptyVars() {
        return new NamingVars("template", "template", "", "", FIXED_NOW, 0, Map.of(), Map.of());
    }

    /** 渲染一个区域并写出；文本原样（含换行），不以行分隔结尾时补一个。 */
    private void writeZone(String zone) {
        try {
            writer.write(zone);
            if (!lineSep.isEmpty() && !zone.endsWith(lineSep)) {
                writer.write(lineSep);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "写模板输出失败（" + CsvSink.describe(e) + "）：" + target, e);
        }
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    /** 文件模板的三个区域；header/footer 可缺省。 */
    private record Zones(String header, String rows, String footer) {
    }

    /** 区域标记的匹配模式：捕获组取区域内容；DOTALL——区域可跨行。 */
    private static Pattern zonePattern(String name) {
        return Pattern.compile("\\{" + name + "}(.*?)\\{/" + name + "}", Pattern.DOTALL);
    }

    /**
     * 读工作区模板文件并按区域标记切分；文件里没有任何标记时整个文件即行主体
     * （最简单的「每行一段」模板）。区域标记之外的残留文本非空就报错。
     */
    private static Zones readZones(Path base, String relative) {
        Path file = base.resolve(relative).normalize();
        if (!file.startsWith(base)) {
            throw new IllegalArgumentException(
                    "模板文件越出工作区：" + relative + "（base=" + base + "）");
        }
        String body;
        try {
            body = com.bb_docs.hermitix.seed.infer.TextReader.readRaw(file).text();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(
                    "无法读取模板文件：" + file + "（" + e.getMessage() + "）");
        }
        String rows = trimZoneEdges(zone(body, "rows"));
        String header = trimZoneEdges(zone(body, "header"));
        String footer = trimZoneEdges(zone(body, "footer"));
        String remainder = body;
        for (String name : List.of("header", "rows", "footer")) {
            remainder = zonePattern(name).matcher(remainder).replaceAll("");
        }
        if (!remainder.isBlank()) {
            String stripped = remainder.strip();
            throw new IllegalArgumentException("模板文件在区域标记之外还有文本（会被丢弃，故拒绝）："
                    + file + "，残留开头：" + stripped.substring(0, Math.min(40, stripped.length())));
        }
        return new Zones(header, rows, footer);
    }

    private static String zone(String text, String name) {
        Matcher m = zonePattern(name).matcher(text);
        return m.find() ? m.group(1) : null;
    }
    /**
     * 区域标记通常独占一行，内容两侧的换行是排版而非数据——各裁掉一个；
     * 行内空格保留（定长模板的缩进可能是数据）。
     */
    private static String trimZoneEdges(String s) {
        if (s == null) {
            return null;
        }
        return s.replaceFirst("^(\\r?\\n)", "").replaceFirst("(\\r?\\n)$", "");
    }
}