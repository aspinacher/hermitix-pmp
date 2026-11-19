package com.bb_docs.hermitix.seed.infer;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Excel 反推（见 docs/03 §4.3）：读表头与若干数据行，**按单元格类型**推断列类型——
 * 精度高于纯文本反推（能直接区分日期、数字、布尔）。
 */
public final class ExcelInferrer {

    public record Inference(boolean hasHeader, List<TableColumn> columns) {
        public Inference {
            columns = List.copyOf(columns);
        }
    }

    private static final int MAX_ROWS = 200;
    private static final Row.MissingCellPolicy BLANK_AS_NULL = Row.MissingCellPolicy.RETURN_BLANK_AS_NULL;
    private static final DateTimeFormatter ISO_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter COMPACT_DATE =
            DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT);

    private ExcelInferrer() {
    }

    public static Inference infer(Path file) {
        try (Workbook workbook = WorkbookFactory.create(file.toFile())) {
            Sheet sheet = workbook.getSheetAt(0);
            if (sheet == null) {
                throw new IllegalArgumentException("Excel 没有工作表");
            }
            List<Row> rows = collectRows(sheet);
            if (rows.isEmpty()) {
                throw new IllegalArgumentException("Excel 没有数据");
            }
            int width = 0;
            for (Row row : rows) {
                width = Math.max(width, row.getLastCellNum());
            }
            if (width <= 0) {
                throw new IllegalArgumentException("Excel 没有列");
            }

            boolean hasHeader = detectHeader(rows);
            if (rows.size() < 2) {
                // 只有 1 行判不出表头与否，但这一行**必须当表头**——否则走通用命名
                // 会把列名丢掉（实测：单行 id,name,amt → 文本/文本2/文本3）。
                throw new IllegalArgumentException("Excel 只有 1 行，无法判定是否有表头"
                        + "（至少需要 2 行：表头 + 1 行数据）");
            }
            List<Row> data = hasHeader ? rows.subList(1, rows.size()) : rows;
            if (data.isEmpty()) {
                throw new IllegalArgumentException("Excel 只有表头，没有数据行");
            }

            List<TableColumn> columns = new ArrayList<>(width);
            Map<String, Integer> nameCount = new HashMap<>();
            for (int c = 0; c < width; c++) {
                TableColumn profile = profile(data, c);
                String header = hasHeader ? headerName(rows.get(0), c) : null;
                String name = header != null ? header : uniqueName(profile.semantic(), nameCount);
                columns.add(new TableColumn(name, profile.semantic(), profile.confidence(),
                        profile.generator(), profile.params()));
            }
            return new Inference(hasHeader, columns);
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取 Excel：" + file, e);
        }
    }

    /**
     * 读工作表为「行 × 列」的文本矩阵，并给出表头判定。
     *
     * <p>与 {@link #infer} 共用同一套读法（跳过空行、只取前 200 行、同一个表头判定）——
     * 免得「反推看到的表头」与「比对看到的表头」不是一回事。
     *
     * @param hasHeader 首行是不是表头
     * @param rows      非空行（**含表头行**）；每行补齐到同一宽度
     */
    public record SheetData(boolean hasHeader, List<List<String>> rows) {
        public SheetData {
            rows = List.copyOf(rows);
        }
    }

    /** 读工作表（供形态比对等「看样例内容」的场景使用）。 */
    public static SheetData sheet(Path file) {
        try (Workbook workbook = WorkbookFactory.create(file.toFile())) {
            Sheet sheet = workbook.getSheetAt(0);
            if (sheet == null) {
                throw new IllegalArgumentException("Excel 没有工作表");
            }
            List<Row> rows = collectRows(sheet);
            if (rows.isEmpty()) {
                throw new IllegalArgumentException("Excel 没有数据");
            }
            int width = widthOf(rows);
            if (width <= 0) {
                throw new IllegalArgumentException("Excel 没有列");
            }
            List<List<String>> matrix = new ArrayList<>(rows.size());
            for (Row row : rows) {
                List<String> cells = new ArrayList<>(width);
                for (int c = 0; c < width; c++) {
                    cells.add(cellText(row, c));
                }
                matrix.add(cells);
            }
            return new SheetData(detectHeader(rows), matrix);
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取 Excel：" + file, e);
        }
    }

    /** 收集非空行（跳过全空行，最多 {@value #MAX_ROWS} 行）。 */
    private static List<Row> collectRows(Sheet sheet) {
        List<Row> rows = new ArrayList<>();
        for (Row row : sheet) {
            if (row != null && !isEmpty(row)) {
                rows.add(row);
            }
            if (rows.size() > MAX_ROWS) {
                break;
            }
        }
        return rows;
    }

    /** 这些行的最大列数。 */
    private static int widthOf(List<Row> rows) {
        int width = 0;
        for (Row row : rows) {
            width = Math.max(width, row.getLastCellNum());
        }
        return width;
    }

    private static TableColumn profile(List<Row> data, int col) {
        List<String> values = new ArrayList<>();
        boolean anyCell = false;
        boolean allDates = true;
        for (Row row : data) {
            Cell cell = row.getCell(col, BLANK_AS_NULL);
            if (cell == null) {
                continue;
            }
            anyCell = true;
            String text = textOf(cell);
            if (text.isEmpty()) {
                continue;
            }
            values.add(text);
            if (!isDateCell(cell)) {
                allDates = false;
            }
        }
        if (values.isEmpty()) {
            return new TableColumn("?", "空白", 0.3, "str", allEmpty(anyCell));
        }
        if (allDates && anyCell) {
            return new TableColumn("?", "日期", 0.95, "date", ", format: \"yyyy-MM-dd\"");
        }
        // **文本形态的日期**：Excel 里最常见的两种来源——从 CSV 导入后仍是文本、
        // 程序用 setCellValue(String) 写进来的——都不带「日期数字格式」。
        // CSV/JSON 两条链路认这两种形态（DelimitedInferrer / JsonInferrer），
        // Excel 这条此前只认「数字 + 日期格式」，于是同一份数据换个载体，
        // 建议生成器就从 date 退化成 str。规则与那两条链路保持一致。
        if (!values.isEmpty() && values.stream().allMatch(v -> isDate(v, ISO_DATE))) {
            return new TableColumn("?", "日期", 0.9, "date", ", format: \"yyyy-MM-dd\"");
        }
        if (!values.isEmpty() && values.stream().allMatch(v -> isDate(v, COMPACT_DATE))) {
            return new TableColumn("?", "日期", 0.9, "date", ", format: \"yyyyMMdd\"");
        }
        if (values.stream().allMatch(v -> v.matches("-?\\d+"))) {
            long min = values.stream().mapToLong(Long::parseLong).min().orElse(0);
            long max = values.stream().mapToLong(Long::parseLong).max().orElse(0);
            return new TableColumn("?", "数字", 0.8, "int", ", min: " + min + ", max: " + max);
        }
        if (values.stream().allMatch(v -> v.matches("-?\\d+(\\.\\d+)?"))
                && values.stream().anyMatch(v -> v.contains("."))) {
            int scale = values.stream().mapToInt(ExcelInferrer::decimals).max().orElse(0);
            return new TableColumn("?", "小数", 0.8, "decimal", ", scale: " + scale);
        }
        int minLen = values.stream().mapToInt(String::length).min().orElse(1);
        int maxLen = values.stream().mapToInt(String::length).max().orElse(8);
        return new TableColumn("?", "文本", 0.5, "str",
                ", minLen: " + Math.max(1, minLen) + ", maxLen: " + Math.max(1, maxLen));
    }

    private static String allEmpty(boolean anyCell) {
        return anyCell ? "该列全为空" : "";
    }

    /** 单元格取值（日期格式化为 yyyy-MM-dd，整数不带小数点）。 */
    private static String textOf(Cell cell) {
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case BOOLEAN -> Boolean.toString(cell.getBooleanCellValue());
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    yield cell.getLocalDateTimeCellValue().toLocalDate().toString();
                }
                double d = cell.getNumericCellValue();
                if (d == Math.rint(d) && !Double.isInfinite(d)) {
                    yield Long.toString((long) d);
                }
                yield BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
            }
            case FORMULA -> cell.getCachedFormulaResultType() == CellType.NUMERIC
                    ? BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString()
                    : cell.getStringCellValue();
            default -> "";
        };
    }

    private static boolean isDateCell(Cell cell) {
        return cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell);
    }

    /** 严格解析日期文本（yyyy-MM-dd / yyyyMMdd），非法日期（如 2026-02-30）不算。 */
    private static boolean isDate(String v, DateTimeFormatter formatter) {
        try {
            LocalDate.parse(v, formatter);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isEmpty(Row row) {
        for (int c = row.getFirstCellNum(); c < row.getLastCellNum(); c++) {
            Cell cell = row.getCell(c, BLANK_AS_NULL);
            if (cell != null && !textOf(cell).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 表头判定：与 {@code DelimitedInferrer.detectHeader} 同一套规则（见 docs/03 §4.3）。
     *
     * <p>早先这里是「首行无非数字单元格 + 至少一列数据全为**数字单元格类型**」。
     * 两个问题：① 对纯文本表（姓名/城市/状态）恒判为无表头，真列名被丢掉；
     * ② 依赖 POI 的单元格类型——用户从文本粘贴或导入 CSV 得到的往往是 STRING 型的
     * "1"/"9.5"，于是永远找不到「数字列」。实测：{@code id,name,amt + 1,tom,9.5}
     * 判为无表头、列名变成 文本/文本2/文本3。
     *
     * <p>改为按**文本形态**判：首行像标识符、或与数据列形态不同，即判为表头。
     */
    private static boolean detectHeader(List<Row> rows) {
        if (rows.size() < 2) {
            return false;
        }
        int width = 0;
        for (Row row : rows) {
            width = Math.max(width, row.getLastCellNum());
        }
        // 1) 首行有任何「值形态」的数字/日期 → 不像表头
        for (int c = 0; c < width; c++) {
            String head = cellText(rows.get(0), c).strip();
            if (looksNumeric(head) || looksLikeDate(head)) {
                return false;
            }
        }
        // 2) 至少一列：数据是数字、首行不是 → 典型表头
        for (int c = 0; c < width; c++) {
            String head = cellText(rows.get(0), c).strip();
            boolean dataNumeric = true;
            boolean any = false;
            for (int r = 1; r < rows.size(); r++) {
                String v = cellText(rows.get(r), c).strip();
                if (v.isEmpty()) {
                    continue;
                }
                any = true;
                if (!looksNumeric(v)) {
                    dataNumeric = false;
                    break;
                }
            }
            if (any && dataNumeric && !looksNumeric(head)) {
                return true;
            }
        }
        // 3) 没有数字列时靠「首行像标识符」兜底
        for (int c = 0; c < width; c++) {
            if (looksLikeFieldName(cellText(rows.get(0), c).strip())) {
                return true;
            }
        }
        return false;
    }

    /** 取单元格文本（越界/空单元格返回空串）。 */
    private static String cellText(Row row, int col) {
        if (row == null || col >= row.getLastCellNum()) {
            return "";
        }
        Cell cell = row.getCell(col, BLANK_AS_NULL);
        return cell == null ? "" : textOf(cell);
    }

    private static boolean looksNumeric(String v) {
        return v.matches("-?\\d+(\\.\\d+)?");
    }

    private static boolean looksLikeDate(String v) {
        return v.matches("\\d{4}-\\d{2}-\\d{2}") || v.matches("\\d{8}");
    }

    /** 像字段名：下划线/点/驼峰/纯英文短词。 */
    private static boolean looksLikeFieldName(String v) {
        return v.matches("[A-Za-z][A-Za-z0-9_.]*") && v.length() <= 32;
    }

    private static String headerName(Row header, int col) {
        Cell cell = header.getCell(col, BLANK_AS_NULL);
        if (cell == null || cell.getCellType() != CellType.STRING) {
            return null;
        }
        String value = cell.getStringCellValue().strip();
        return value.isEmpty() ? null : value;
    }

    private static int decimals(String v) {
        int dot = v.indexOf('.');
        return dot < 0 ? 0 : v.length() - dot - 1;
    }

    private static String uniqueName(String base, Map<String, Integer> counts) {
        int n = counts.merge(base, 1, Integer::sum);
        return n == 1 ? base : base + n;
    }
}
