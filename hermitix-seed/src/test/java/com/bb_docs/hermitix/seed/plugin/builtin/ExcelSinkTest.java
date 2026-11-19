package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExcelSinkTest {

    private record Ctx(Path target, Charset encoding, Map<String, Object> options) implements SinkContext {
    }

    private static RowData row(long index, int id, String amount, String name) {
        return new RowData("t", index, index, List.of(
                new RowData.NamedValue("编号", Value.ofInt(id)),
                new RowData.NamedValue("金额", Value.ofDecimal(new BigDecimal(amount))),
                new RowData.NamedValue("名称", Value.of(name))));
    }

    @Test
    void writesHeaderAndTypedCells(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("t.xlsx");
        ExcelSink sink = new ExcelSink();
        sink.open(new Ctx(out, StandardCharsets.UTF_8, Map.of()));
        sink.write(row(0, 42, "12.34", "文本"));
        sink.write(row(1, 7, "1.00", "另一行"));
        sink.close();

        try (Workbook workbook = WorkbookFactory.create(out.toFile())) {
            Sheet sheet = workbook.getSheetAt(0);
            assertEquals("编号", sheet.getRow(0).getCell(0).getStringCellValue(), "表头");
            assertEquals("名称", sheet.getRow(0).getCell(2).getStringCellValue());
            assertEquals(42.0, sheet.getRow(1).getCell(0).getNumericCellValue(), "整数应为数字型单元格");
            assertEquals(12.34, sheet.getRow(1).getCell(1).getNumericCellValue(), 0.001,
                    "小数应为数字型单元格");
            assertEquals("文本", sheet.getRow(1).getCell(2).getStringCellValue(), "文本应为字符串型");
            assertEquals(7.0, sheet.getRow(2).getCell(0).getNumericCellValue());
        }
    }

    /**
     * close 必须**幂等**：ExcelSink 第二次 close 会拿已 close 的工作簿重写一次，
     * 那会**用一份空表覆盖掉真实产物**——比抛异常更糟，因为它不报错。
     */
    @Test
    void closeIsIdempotentAndDoesNotBlankTheFile(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("twice.xlsx");
        ExcelSink sink = new ExcelSink();
        sink.open(new Ctx(out, StandardCharsets.UTF_8, Map.of()));
        sink.write(row(0, 1, "1.00", "文本"));
        sink.close();
        long firstSize = Files.size(out);
        sink.close();

        assertEquals(firstSize, Files.size(out), "第二次 close 不应改动产物");
        try (Workbook workbook = WorkbookFactory.create(out.toFile())) {
            Sheet sheet = workbook.getSheetAt(0);
            assertEquals(2, sheet.getLastRowNum() + 1,
                    "表头 + 1 数据行应仍在（未被空表覆盖）");
            assertEquals(1.0, sheet.getRow(1).getCell(0).getNumericCellValue());
        }
    }
}
