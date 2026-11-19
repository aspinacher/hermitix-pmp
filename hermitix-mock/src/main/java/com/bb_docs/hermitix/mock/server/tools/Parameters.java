package com.bb_docs.hermitix.mock.server.tools;

import com.bb_docs.hermitix.mock.server.base.Csv;
import com.bb_docs.hermitix.mock.server.base.Json;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 参数化工具（脚本 {@code request.tools.params}）：CSV / JSON / YAML / Excel 数据驱动。
 *
 * <p>典型用法：{@code def row = request.tools.params.csv("data/cards.csv").next()}——
 * 每次请求拿一行，字段按表头名访问（{@code row.acct}）。
 *
 * <p><b>路径安全</b>：所有相对路径限定在**参数根目录**内（与 M01 文件 API 的
 * zip-slip 同款判据）——{@code ../} 逃逸拒做。
 *
 * <p>各格式口径：
 * <ul>
 *   <li>CSV：RFC 4180（复用 {@link Csv}，已处理引号/换行/BOM）；首行表头</li>
 *   <li>JSON：**对象数组** {@code [{"a":1}]}；或对象包数组 {@code {"rows":[...]}}</li>
 *   <li>YAML：同上结构（{@code - a: 1}）</li>
 *   <li>Excel：第一个 sheet，首行表头，单元格按显示值取（{@link DataFormatter}）</li>
 * </ul>
 */
public final class Parameters {

    /** 参数文件根目录（相对路径在此之下解析）。 */
    private final Path baseDir;

    public Parameters(Path baseDir) {
        this.baseDir = baseDir == null ? Path.of("files") : baseDir;
    }

    // ===== 文件数据源 =====

    /** CSV 文件 → 数据集。 */
    public ParamSet csv(String relativePath) {
        return new ParamSet(Csv.read(readFile(relativePath)));
    }

    /** CSV 文本（内嵌在脚本里的小数据表）→ 数据集。 */
    public ParamSet inlineCsv(String csvText) {
        return new ParamSet(Csv.read(csvText));
    }

    /** JSON 文件 → 数据集。 */
    public ParamSet json(String relativePath) {
        return fromJsonText(readFile(relativePath));
    }

    /** JSON 文本 → 数据集。 */
    public ParamSet fromJsonText(String jsonText) {
        try {
            Object root = Json.MAPPER.readValue(jsonText, Object.class);
            return new ParamSet(toRows(root));
        } catch (Exception e) {
            throw new IllegalArgumentException("参数化 JSON 解析失败: " + e.getMessage(), e);
        }
    }

    /** YAML 文件 → 数据集。 */
    public ParamSet yaml(String relativePath) {
        Object root = new Yaml().load(readFile(relativePath));
        return new ParamSet(toRows(root));
    }

    /** Excel 文件（.xlsx/.xls）→ 数据集（第一个 sheet）。 */
    public ParamSet excel(String relativePath) {
        return excelSheet(relativePath, 0);
    }

    /** Excel 指定 sheet（按序号）→ 数据集。 */
    public ParamSet excelSheet(String relativePath, int sheetIndex) {
        Path p = resolve(relativePath);
        try (InputStream in = Files.newInputStream(p); Workbook wb = WorkbookFactory.create(in)) {
            if (sheetIndex < 0 || sheetIndex >= wb.getNumberOfSheets()) {
                throw new IllegalArgumentException("Excel sheet 序号越界: " + sheetIndex
                    + "（共 " + wb.getNumberOfSheets() + " 个）");
            }
            return fromSheet(wb.getSheetAt(sheetIndex));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("读取 Excel 失败 " + p + ": " + e.getMessage(), e);
        }
    }

    /** 参数根目录（排障用）。 */
    public String baseDir() {
        return baseDir.toAbsolutePath().normalize().toString();
    }

    // ===== 内部 =====

    private ParamSet fromSheet(Sheet sheet) {
        DataFormatter formatter = new DataFormatter();
        List<String> headers = new ArrayList<>();
        List<List<String>> data = new ArrayList<>();
        for (Row row : sheet) {
            if (row == null) {
                continue;
            }
            List<String> cells = new ArrayList<>();
            int last = row.getLastCellNum();
            for (int c = 0; c < Math.max(last, 0); c++) {
                Cell cell = row.getCell(c);
                cells.add(cell == null ? "" : formatter.formatCellValue(cell));
            }
            if (headers.isEmpty()) {
                headers = cells;
            } else {
                data.add(cells);
            }
        }
        return ParamSet.of(headers, data);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, String>> toRows(Object root) {
        Object list = root;
        if (root instanceof Map<?, ?> m && m.get("rows") instanceof List<?> r) {
            list = r;   // 兼容 {"rows": [...]} 包裹形态
        }
        if (!(list instanceof List<?> l)) {
            throw new IllegalArgumentException("参数化数据须为对象数组（或 {\"rows\": [...]} 包裹形态）");
        }
        List<Map<String, String>> out = new ArrayList<>();
        for (Object item : l) {
            if (!(item instanceof Map<?, ?> mm)) {
                throw new IllegalArgumentException("参数化数组元素须为对象，实际: " + item);
            }
            Map<String, String> row = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : mm.entrySet()) {
                row.put(String.valueOf(e.getKey()), e.getValue() == null ? "" : String.valueOf(e.getValue()));
            }
            out.add(row);
        }
        return out;
    }

    private String readFile(String relativePath) {
        Path p = resolve(relativePath);
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("读取参数文件失败 " + p + ": " + e.getMessage(), e);
        }
    }

    /** 解析相对路径并做**逃逸校验**（与 M01 文件 API 的 zip-slip 同款判据）。 */
    private Path resolve(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new IllegalArgumentException("参数文件路径不能为空");
        }
        Path root = baseDir.toAbsolutePath().normalize();
        Path target = root.resolve(relativePath).normalize();
        if (!target.startsWith(root)) {
            throw new SecurityException("参数文件路径逃逸被拒: " + relativePath + "（根: " + root + "）");
        }
        return target;
    }
}
