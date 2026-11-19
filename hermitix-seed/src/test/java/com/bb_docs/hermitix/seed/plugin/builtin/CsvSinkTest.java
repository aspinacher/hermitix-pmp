package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CSV 输出端：表头选项、转义、幂等关闭。 */
class CsvSinkTest {

    private record Ctx(Path target, Map<String, Object> options) implements SinkContext {
        @Override
        public java.nio.charset.Charset encoding() {
            return StandardCharsets.UTF_8;
        }
    }

    private static RowData row(long index) {
        return new RowData("t", index, index, List.of(
                new RowData.NamedValue("custNo", Value.of("C" + String.format("%04d", index + 1))),
                new RowData.NamedValue("name", Value.of("客户" + index)),
                new RowData.NamedValue("note", Value.of("备注" + index))));
    }

    /** 默认**不写表头**——与既有行为一致，不悄悄改变已有 CSV 产物的形态。 */
    @Test
    void noHeaderByDefault(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("a.csv");
        CsvSink sink = new CsvSink();
        sink.open(new Ctx(out, Map.of()));
        sink.write(row(0));
        sink.write(row(1));
        sink.close();

        List<String> lines = Files.readAllLines(out, StandardCharsets.UTF_8);
        assertEquals(2, lines.size(), "默认只写数据行");
        assertTrue(lines.get(0).startsWith("C0001,"), lines.get(0));
    }

    @Test
    void writesHeaderWhenAsked(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("b.csv");
        CsvSink sink = new CsvSink();
        sink.open(new Ctx(out, Map.of("header", true)));
        sink.write(row(0));
        sink.write(row(1));
        sink.close();

        List<String> lines = Files.readAllLines(out, StandardCharsets.UTF_8);
        assertEquals(3, lines.size(), "表头 + 2 数据行");
        assertEquals("custNo,name,note", lines.get(0));
        assertTrue(lines.get(1).startsWith("C0001,"), lines.get(1));
    }

    /** 表头只写一次，不随每行重复。 */
    @Test
    void headerWrittenOnlyOnce(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("c.csv");
        CsvSink sink = new CsvSink();
        sink.open(new Ctx(out, Map.of("header", true)));
        for (int i = 0; i < 10; i++) {
            sink.write(row(i));
        }
        sink.close();

        long headCount = Files.readAllLines(out, StandardCharsets.UTF_8).stream()
                .filter(l -> l.startsWith("custNo,name,note")).count();
        assertEquals(1, headCount);
    }

    /** 含分隔符/引号/换行的单元格必须加引号并转义内部引号。 */
    @Test
    void escapesCellsProperly(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("d.csv");
        CsvSink sink = new CsvSink();
        sink.open(new Ctx(out, Map.of("header", true)));
        sink.write(new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("a", Value.of("x,y")),          // 含分隔符
                new RowData.NamedValue("b", Value.of("他说\"你好\"")),   // 含引号
                new RowData.NamedValue("c", Value.of("多行\n文本")))));  // 含换行
        sink.close();

        // 直接比**原始字节**：readAllLines 不认引号、会把引号内的换行也拆开，
        // 所以这里按文件内容断言（那才是真正的产物）。
        String raw = Files.readString(out, StandardCharsets.UTF_8);
        assertEquals("a,b,c" + System.lineSeparator()
                + "\"x,y\",\"他说\"\"你好\"\"\",\"多行\n文本\"" + System.lineSeparator(), raw);
    }

    /** close 幂等（此前只有 FixedFileSink 等做了，CsvSink 也补上）。 */
    @Test
    void closeIsIdempotent(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("e.csv");
        CsvSink sink = new CsvSink();
        sink.open(new Ctx(out, Map.of()));
        sink.write(row(0));
        sink.close();
        long size = Files.size(out);
        sink.close();
        assertEquals(size, Files.size(out), "重复 close 不应改动文件");
    }
}
