package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Word 输出端（docs/31 #21、docs/32 MDU-9）：**模板填充**——工作区放一份
 * {@code .docx} 模板（合同/通知书），占位符 {@code ${字段}} 按行替换，一行一份文档。
 *
 * <p>参数：{@code template}（工作区相对路径，必填）、{@code fields}（可填充字段
 * 白名单，默认全部）。替换覆盖正文段落、表格单元格、页眉/页脚；段内跨 run 的
 * 占位符会先合并再替换（保留段落首 run 的样式——跨 run 逐段保样式是 POI 的
 * 已知深水区，此处明确取舍）。
 *
 * <p>占位符字段在本行不存在 → 报错并列出全部缺失——交付出去的合同里躺着
 * 未替换的 {@code ${…}} 比失败恶劣得多。确定性：文档元数据 created/modified
 * 固定为 2000-01-01（POI 默认写当前时间，会破坏逐字节复现）。
 */
public final class WordSink implements Sink {

    private static final Pattern TOKEN = Pattern.compile("\\$\\{([^}]+)}");

    private Path target;
    private Path templateFile;
    private byte[] templateBytes;
    private List<String> fields = List.of();

    @Override
    public String type() {
        return "word";
    }

    @Override
    public void open(SinkContext ctx) {
        target = ctx.target();
        Map<String, Object> options = ctx.options();
        String relative = options.get("template") == null
                ? null : String.valueOf(options.get("template"));
        if (relative == null || relative.isBlank()) {
            throw new IllegalArgumentException("word 输出缺少 template 参数（工作区 .docx 模板路径）");
        }
        templateFile = ctx.base().resolve(relative).normalize();
        if (!templateFile.startsWith(ctx.base())) {
            throw new IllegalArgumentException("模板越出工作区：" + relative);
        }
        if (!Files.isRegularFile(templateFile)) {
            throw new IllegalArgumentException("Word 模板不存在：" + templateFile);
        }
        if (options.get("fields") instanceof List<?> list) {
            fields = list.stream().map(String::valueOf).toList();
        }
        if (ctx.base() == null) {
            throw new IllegalStateException(
                    "word 输出需要工作区目录（SinkContext.base()），当前上下文未提供");
        }
        try {
            templateBytes = Files.readAllBytes(templateFile);
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取 Word 模板：" + templateFile, e);
        }
    }

    @Override
    public void write(RowData row) {
        Map<String, String> values = new java.util.LinkedHashMap<>();
        for (RowData.NamedValue nv : row.values()) {
            values.put(nv.name(), nv.value() == null || nv.value().asText() == null
                    ? "" : nv.value().asText());
        }
        for (String field : fields) {
            if (!values.containsKey(field)) {
                throw new IllegalArgumentException(
                        "word 模板填充引用了本行不存在的字段：" + field);
            }
        }
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(templateBytes))) {
            Set<String> missing = new LinkedHashSet<>();
            for (XWPFParagraph p : doc.getParagraphs()) {
                replaceInParagraph(p, values, missing);
            }
            for (XWPFTable table : doc.getTables()) {
                for (var tr : table.getRows()) {
                    for (XWPFTableCell cell : tr.getTableCells()) {
                        for (XWPFParagraph p : cell.getParagraphs()) {
                            replaceInParagraph(p, values, missing);
                        }
                    }
                }
            }
            doc.getHeaderList().forEach(h ->
                    h.getParagraphs().forEach(p -> replaceInParagraph(p, values, missing)));
            doc.getFooterList().forEach(f ->
                    f.getParagraphs().forEach(p -> replaceInParagraph(p, values, missing)));
            if (!missing.isEmpty()) {
                throw new IllegalArgumentException(
                        "Word 模板里的占位符在本行找不到字段：" + missing
                                + "（本行字段：" + values.keySet() + "）");
            }
            // 元数据时间固定：POI 默认写当前时刻，同种子两次跑出的 docx 会不同
            java.util.Date fixed = new GregorianCalendar(2000, Calendar.JANUARY, 1).getTime();
            doc.getProperties().getCoreProperties().setCreated(java.util.Optional.of(fixed));
            doc.getProperties().getCoreProperties().setModified(java.util.Optional.of(fixed));
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            doc.write(Files.newOutputStream(target));
        } catch (IOException e) {
            throw new UncheckedIOException("写 Word 文档失败：" + target, e);
        }
    }

    /** 段内替换：合并整段文本后替换，结果写回首 run（保留其样式），其余 run 移除。 */
    private void replaceInParagraph(XWPFParagraph p, Map<String, String> values,
                                    Set<String> missing) {
        String text = p.getParagraphText();
        if (!text.contains("${")) {
            return;
        }
        Matcher m = TOKEN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String key = m.group(1).trim();
            String value = values.get(key);
            if (value == null) {
                missing.add(key);
                value = m.group(0);   // 保位：让报错信息能定位，同时不产出半替换文档
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        String replaced = sb.toString();
        for (int i = p.getRuns().size() - 1; i >= 1; i--) {
            p.removeRun(i);
        }
        if (!p.getRuns().isEmpty()) {
            p.getRuns().get(0).setText(replaced, 0);
        } else {
            p.createRun().setText(replaced);
        }
    }

    @Override
    public void close() {
        // 每行独立落盘（write 即保存），无累计资源
    }

    @Override
    public List<Path> artifacts() {
        return target == null ? List.of() : List.of(target);
    }
}
