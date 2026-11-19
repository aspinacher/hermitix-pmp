package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.apache.poi.ooxml.POIXMLProperties;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Excel **模板填充**输出端（docs/31 #18、docs/32 MDU-14）：行方给一份 .xlsx 模板
 * （带样式、合并单元格、表头），把每行数据填进去——与 {@link ExcelSink}（流式
 * 从零建表）互补，覆盖「按模板交数」这一真实场景。
 *
 * <p>参数：{@code template}（工作区相对路径，必填）、{@code sheet}（默认第一个）、
 * {@code mode}：{@code perRow}（默认，每行一份 xlsx，配 {@code {值:字段}} 命名）
 * 或 {@code append}（所有行追加进同一份工作簿）。占位符 {@code {{字段}}} 写在
 * 模板的任意单元格；填写保留单元格既有样式。
 *
 * <p>元数据时间戳固定为 epoch（与 {@link ExcelSink} 同理），保证同数据两次产出
 * 逐字节一致。模板文件按工作区路径解析（{@code SinkContext.base()} 即
 * Task.dictBase，跨进程也拿得到）。
 */
public final class ExcelTemplateSink implements Sink {

    private static final Pattern TOKEN = Pattern.compile("\\{\\{([^{}]+)}}");
    /** 模板元数据固定时间戳：xlsx 内 PDFBox 同款随机源，poi 默认写墙钟。 */
    private static final Date EPOCH = Date.from(Instant.EPOCH);

    /**
     * zip 条目固定时间（1980-01-01T00:00:02 本地）：DOS 时间戳最早可表达的一天，
     * 口径与 {@code ZipPostProcessor} 完全一致。POI 的 {@code write()} 用墙钟，
     * 会让同数据两次产出的 xlsx 逐字节不同（replay 永远不一致）。
     */
    private static final long FIXED_MILLIS = java.time.LocalDateTime
            .of(1980, 1, 1, 0, 0, 2)
            .atZone(java.time.ZoneId.systemDefault())
            .toInstant().toEpochMilli();

    private Path template;
    private Path target;
    private boolean appendMode;
    private Workbook workbook;   // append 模式复用一个工作簿
    private Sheet sheet;
    private int nextRow;

    @Override
    public String type() {
        return "excel-template";
    }

    @Override
    public void open(SinkContext ctx) {
        Map<String, Object> options = ctx.options();
        String rel = options.get("template") == null ? null
                : String.valueOf(options.get("template"));
        if (rel == null || rel.isBlank()) {
            throw new IllegalArgumentException("excel-template 缺少 template 参数（工作区 .xlsx 模板路径）");
        }
        Path base = ctx.base();
        if (base == null) {
            throw new IllegalStateException("excel-template 需要工作区目录（SinkContext.base()）");
        }
        template = base.resolve(rel).normalize();
        if (!Files.isRegularFile(template)) {
            throw new IllegalArgumentException("Excel 模板不存在：" + template);
        }
        target = ctx.target();
        appendMode = "append".equalsIgnoreCase(
                options.get("mode") == null ? "perRow" : String.valueOf(options.get("mode")));
        if (appendMode) {
            workbook = loadTemplate();
            sheet = pickSheet(workbook, options.get("sheet"));
            nextRow = nextFreeRow(sheet);
        }
    }

    @Override
    public void write(RowData row) {
        if (!appendMode) {
            workbook = loadTemplate();
            sheet = pickSheet(workbook, null);
        }
        Map<String, String> values = valuesOf(row);
        for (Row r : sheet) {
            for (Cell cell : r) {
                fillCell(cell, values);
            }
        }
        if (appendMode) {
            nextRow = sheet.getLastRowNum() + 1;
            return;                      // 循环外统一落盘
        }
        writeOut();
    }

    @Override
    public void close() {
        if (!appendMode || workbook == null) {
            return;
        }
        writeOut();
    }

    /**
     * 落盘：**固定 zip 条目时间戳 + 排序 + 自行写包**。
     *
     * <p>POI 的 {@code XSSFWorkbook.write(OutputStream)} 内部走 OPC 的
     * {@code ZipOutputStreamSource}，每个 zip entry 用**墙钟时间**——docProps
     * 固定 epoch 只解决了元数据那一层，zip 条目时间照样让同数据两次产出的
     * xlsx 逐字节不同（replay 永远不一致）。故这里自己按 PackagePart 写包，
     * 口径与 {@code ZipPostProcessor} 完全一致（固定 DOS 时间戳、按名排序）。
     */
    private void writeOut() {
        try (OutputStream out = Files.newOutputStream(target)) {
            // 第一步：让 POI 自己写一份完整合法的 xlsx（metadata/core.xml 必须走它的
            // getter/setter，直接操作 PackagePart 会被 OPC 拒绝——实测踩过）
            byte[] raw;
            try (ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
                workbook.write(buf);
                raw = buf.toByteArray();
            }
            // 第二步：zip 规范化——固定条目时间戳 + 按名排序（口径同 ZipPostProcessor）。
            // POI 的 ZipOutputStreamSource 给每个 entry 写**墙钟时间**，同数据两次产出的
            // xlsx 会逐字节不同（replay 永远不一致）；这里重写条目即可复现。
            List<Map.Entry<String, byte[]>> entries = new java.util.ArrayList<>();
            try (ZipInputStream zipIn = new ZipInputStream(new ByteArrayInputStream(raw))) {
                ZipEntry e;
                while ((e = zipIn.getNextEntry()) != null) {
                    entries.add(Map.entry(e.getName(), zipIn.readAllBytes()));
                }
            }
            entries.sort(java.util.Comparator.comparing(Map.Entry::getKey));
            try (ZipOutputStream zip = new ZipOutputStream(out)) {
                for (Map.Entry<String, byte[]> entry : entries) {
                    ZipEntry fixed = new ZipEntry(entry.getKey());
                    fixed.setTime(FIXED_MILLIS);
                    zip.putNextEntry(fixed);
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("写 Excel 失败：" + target + "：" + e.getMessage(), e);
        } finally {
            closeQuietly(workbook);
            workbook = null;
        }
    }

    @Override
    public List<Path> artifacts() {
        return target == null ? List.of() : List.of(target);
    }

    private Workbook loadTemplate() {
        try (InputStream in = Files.newInputStream(template)) {
            Workbook wb = new XSSFWorkbook(in);
            POIXMLProperties.CoreProperties props;
            try {
                props = ((XSSFWorkbook) wb).getProperties().getCoreProperties();
            } catch (Exception e) {
                return wb;   // 非 XSSF（.xls）：元数据接口不同，跳过固定
            }
            props.setCreated(Optional.of(EPOCH));
            props.setModified(Optional.of(EPOCH));
            props.setLastModifiedByUser("hermitix-seed");
            return wb;
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取 Excel 模板：" + template, e);
        }
    }

    private static Sheet pickSheet(Workbook wb, Object name) {
        if (name != null) {
            Sheet s = wb.getSheet(String.valueOf(name));
            if (s == null) {
                throw new IllegalArgumentException("模板里不存在工作表：" + name);
            }
            return s;
        }
        return wb.getSheetAt(0);
    }

    /** append 模式找起始行：第一处空行（含占位符已填充的视为占用）。 */
    private static int nextFreeRow(Sheet sheet) {
        for (int i = sheet.getLastRowNum() + 1; i > 0; i--) {
            Row r = sheet.getRow(i - 1);
            if (r != null && r.getLastCellNum() > 0) {
                return i;
            }
        }
        return 0;
    }

    private static Map<String, String> valuesOf(RowData row) {
        Map<String, String> values = new java.util.HashMap<>();
        for (RowData.NamedValue nv : row.values()) {
            values.put(nv.name(), nv.value() == null || nv.value().asText() == null
                    ? "" : nv.value().asText());
        }
        return values;
    }

    /** 填单元格：替换 {{字段}}，保留样式；数字字面量转数值单元格。 */
    private static void fillCell(Cell cell, Map<String, String> values) {
        String text = asText(cell);
        if (!text.contains("{{")) {
            return;
        }
        Matcher m = TOKEN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String key = m.group(1).trim();
            String value = values.get(key);
            if (value == null) {
                throw new IllegalArgumentException("模板占位符 {{" + key
                        + "}} 在本行找不到字段（本行字段：" + values.keySet() + "）");
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        String replaced = sb.toString();
        cell.setCellValue(replaced);
        if (replaced.matches("-?\\d+(\\.\\d+)?([eE]-?\\d+)?")) {
            try {
                cell.setCellValue(Double.parseDouble(replaced));
            } catch (NumberFormatException ignored) {
                // 超范围数字（如长流水号）保持文本，不抛——文本比科学计数法可读
            }
        }
    }

    private static String asText(Cell cell) {
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> DateUtil.isCellDateFormatted(cell)
                    ? String.valueOf(cell.getDateCellValue())
                    : new DataFormatter().formatCellValue(cell);
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case FORMULA -> cell.getCellFormula();
            default -> "";
        };
    }

    private static void closeQuietly(Workbook wb) {
        try {
            wb.close();
        } catch (IOException ignored) {
            // 已写盘，关闭失败不影响产物
        }
    }
}
