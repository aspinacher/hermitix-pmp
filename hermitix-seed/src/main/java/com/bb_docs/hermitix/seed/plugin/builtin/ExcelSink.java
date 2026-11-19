package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.FieldType;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.apache.poi.ooxml.POIXMLProperties;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.Optional;

/**
 * Excel 输出端（见 docs/04 §5、docs/19 §2）：用 POI **SXSSF 流式**写入，百万行不爆内存。
 *
 * <p>参数：{@code sheet}（工作表名，默认 {@code Sheet1}）、{@code header}（是否写表头，默认是）。
 * 列顺序即字段顺序；单元格类型按字段值类型设置（数字/日期/布尔/文本）。
 */
public final class ExcelSink implements Sink {

    /** 固定的元数据时间戳：保证同一份数据两次导出的 xlsx 字节一致（复现/核验才不会误判）。 */
    private static final Date EPOCH = Date.from(Instant.EPOCH);

    private SXSSFWorkbook workbook;
    private Sheet sheet;
    private CellStyle dateStyle;
    private Path target;
    private boolean closed;
    private boolean withHeader;
    private boolean headerWritten;
    private int rowIndex;

    @Override
    public String type() {
        return "excel";
    }

    @Override
    public void open(SinkContext ctx) {
        target = ctx.target();
        withHeader = !Boolean.FALSE.equals(ctx.options().get("header"));
        workbook = new SXSSFWorkbook(100);
        pinMetadata(workbook);
        sheet = workbook.createSheet(String.valueOf(ctx.options().getOrDefault("sheet", "Sheet1")));
        dateStyle = workbook.createCellStyle();
        dateStyle.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd"));
    }

    /**
     * 固定工作簿元数据时间戳。
     *
     * <p>POI 默认把**当前墙钟时间**写进 {@code docProps/core.xml} 的 created/modified，
     * 导致同一份数据两次导出的 xlsx 字节不同——复现（replay）与核验（verify）会误判为
     * 「内容被改动」。既然造数要求可复现，元数据也必须可复现。
     */
    private static void pinMetadata(SXSSFWorkbook workbook) {
        POIXMLProperties.CoreProperties properties = workbook.getXSSFWorkbook()
                .getProperties().getCoreProperties();
        properties.setCreated(Optional.of(EPOCH));
        properties.setModified(Optional.of(EPOCH));
        properties.setLastModifiedByUser("hermitix-seed");
    }

    @Override
    public void write(RowData row) {
        if (!headerWritten) {
            if (withHeader) {
                Row header = sheet.createRow(rowIndex++);
                int column = 0;
                for (RowData.NamedValue nv : row.values()) {
                    header.createCell(column++).setCellValue(nv.name());
                }
            }
            headerWritten = true;
        }
        Row sheetRow = sheet.createRow(rowIndex++);
        int column = 0;
        for (RowData.NamedValue nv : row.values()) {
            setCell(sheetRow.createCell(column++), nv.value());
        }
    }

    @Override
    /** 幂等：重复调用会重用已 close 的工作簿，**写出一份空表覆盖掉真实产物**。 */
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (OutputStream out = Files.newOutputStream(target)) {
                workbook.write(out);
            }
            workbook.close();
            workbook.dispose();   // 清理 SXSSF 临时文件
        } catch (IOException e) {
            throw new UncheckedIOException("写 Excel 失败：" + target, e);
        }
    }

    @Override
    public java.util.List<Path> artifacts() {
        return target == null ? java.util.List.of() : java.util.List.of(target);
    }

    private void setCell(Cell cell, Value value) {
        if (value == null || value.isNull()) {
            return;
        }
        if (value.type() == FieldType.DATE && value.raw() instanceof LocalDate date) {
            cell.setCellValue(date);
            cell.setCellStyle(dateStyle);
            return;
        }
        if (value.raw() instanceof BigDecimal decimal) {
            cell.setCellValue(decimal.doubleValue());
            return;
        }
        if (value.raw() instanceof Long number) {
            cell.setCellValue(number.doubleValue());
            return;
        }
        if (value.raw() instanceof Boolean bool) {
            cell.setCellValue(bool);
            return;
        }
        cell.setCellValue(value.asText());
    }
}
