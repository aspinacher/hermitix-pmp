package com.bb_docs.hermitix.seed.infer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 样例读取：定长切行、编码探测、BOM/CRLF 边界，以及**只读前若干行**的内存上界。
 */
class SampleReaderTest {

    private static final Charset GBK = Charset.forName("GBK");

    /** 生成一个 width **字节**定宽的样例文件（每行都以 \n 结尾）。 */
    private static Path fixedFile(Path dir, String name, Charset cs, List<String> values, int width)
            throws Exception {
        StringBuilder sb = new StringBuilder();
        for (String v : values) {
            int used = v.getBytes(cs).length;
            if (used > width) {
                throw new IllegalArgumentException("值超宽：" + v);
            }
            sb.append(v).append(" ".repeat(width - used));   // 填充按**字符**算，但只补 ASCII 空格
            sb.append('\n');
        }
        Path file = dir.resolve(name);
        Files.write(file, sb.toString().getBytes(cs));
        return file;
    }

    @Test
    void detectsGbkAndReportsByteWidth(@TempDir Path dir) throws Exception {
        Path file = fixedFile(dir, "gbk.txt", GBK, List.of("0012张三", "0013李四"), 14);
        SampleReader.Sample sample = SampleReader.read(file);

        assertEquals(GBK, sample.encoding(), "含中文且行宽恒定 → 应判为 GBK");
        assertEquals(14, sample.byteWidth());
        assertEquals(2, sample.rawLines().size());
        // lines() 是**原样解码**（只做切行/去 BOM），去填充由反推阶段的 profile() 负责
        assertEquals("0012张三      ", sample.lines().get(0));
        assertEquals("0013李四      ", sample.lines().get(1));
    }

    @Test
    void detectsUtf8ForPlainAscii(@TempDir Path dir) throws Exception {
        Path file = fixedFile(dir, "ascii.txt", StandardCharsets.UTF_8,
                List.of("OD000001", "OD000002"), 8);
        assertEquals(StandardCharsets.UTF_8, SampleReader.read(file).encoding());
    }

    @Test
    void stripsUtf8Bom(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("bom.txt");
        Files.write(file, java.util.Arrays.copyOfRange(
                new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, 0, 0));
        byte[] body = "OD000001\nOD000002\n".getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[3 + body.length];
        System.arraycopy(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, 0, all, 0, 3);
        System.arraycopy(body, 0, all, 3, body.length);
        Files.write(file, all);

        SampleReader.Sample sample = SampleReader.read(file);
        assertEquals(8, sample.byteWidth(), "BOM 不应算进行宽");
        assertEquals("OD000001", sample.lines().get(0));
    }

    @Test
    void acceptsCrlfLineEndings(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("crlf.txt");
        Files.write(file, "OD000001\r\nOD000002\r\n".getBytes(StandardCharsets.UTF_8));

        SampleReader.Sample sample = SampleReader.read(file);
        assertEquals(8, sample.byteWidth(), "行宽的 \\r 应被吞掉");
        assertEquals("OD000001", sample.lines().get(0));
    }

    @Test
    void rejectsRaggedLines(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("ragged.txt");
        Files.write(file, "OD000001\nOD2\n".getBytes(StandardCharsets.UTF_8));

        assertThrows(IllegalArgumentException.class, () -> SampleReader.read(file),
                "各行字节长度不一致时应明确报错");
    }

    @Test
    void rejectsRaggednessBeyondTheSampledPrefix(@TempDir Path dir) throws Exception {
        // 前 200 行全是 8 字节、第 201 行突然 9 字节：只看样本行数会漏掉，
        // 这正是「必须流式扫全文件核对行宽」的原因。
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 250; i++) {
            sb.append(String.format("OD%06d", i)).append('\n');
        }
        sb.append("ODTOOLONG\n");
        Path file = dir.resolve("late-ragged.txt");
        Files.write(file, sb.toString().getBytes(StandardCharsets.UTF_8));

        assertThrows(IllegalArgumentException.class, () -> SampleReader.read(file));
    }

    @Test
    void needsAtLeastTwoLines(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("one.txt");
        Files.write(file, "OD000001\n".getBytes(StandardCharsets.UTF_8));

        assertThrows(IllegalArgumentException.class, () -> SampleReader.read(file));
    }

    /**
     * 内存上界：读样例不应把整个文件读进堆。
     *
     * <p>早先 {@code readAllBytes} 读全文件并同时持有全部原始行与解码行，
     * 实测 5 MB 样例占 74 MB 堆（约 14 倍），32 MB 堆下直接 OOM；
     * 银行/政务的定长样例动辄数百 MB。
     *
     * <p>断言两次：**只取前 200 行样本**，且**堆增量不随文件大小增长**。
     * 只用行数断言是无效的——「读全文件再截断」同样只留 200 行，
     * 第一版断言就是这么写成空保护的（红测还原旧行为竟然通过，实测踩到过）。
     */
    @Test
    void samplesOnlyTheFirstLinesNoMatterHowLargeTheFile(@TempDir Path dir) throws Exception {
        assertEquals(200, SampleReader.read(sampleOf(dir, 5_000)).rawLines().size(),
                "无论文件多大，样本行数应固定为前 200 行");

        long small = heapAfterReading(sampleOf(dir, 5_000));
        long large = heapAfterReading(sampleOf(dir, 600_000));
        long deltaMb = (large - small) / 1024 / 1024;

        System.out.println("[样例读取] 5 千行堆增量 " + small / 1024 / 1024 + "MB，"
                + "60 万行堆增量 " + large / 1024 / 1024 + "MB，差 " + deltaMb + "MB");

        assertEquals(200, SampleReader.read(sampleOf(dir, 600_000)).rawLines().size());
        // 文件从 4 万字节涨到 540 万字节，堆增量应几乎不变（都是 200 行样本的常数占用）
        assertTrue(deltaMb < 32,
                "堆增量不应随文件大小增长：5 千行 " + small / 1024 / 1024 + "MB → 60 万行 "
                        + large / 1024 / 1024 + "MB（差 " + deltaMb + "MB）");
    }

    private static Path sampleOf(Path dir, int rows) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows; i++) {
            sb.append(String.format("OD%06d", i)).append('\n');
        }
        Path file = dir.resolve("huge_" + rows + ".txt");
        Files.write(file, sb.toString().getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private static long heapAfterReading(Path file) {
        forceGc();
        long before = usedHeap();
        SampleReader.read(file);
        return usedHeap() - before;
    }

    private static void forceGc() {
        for (int i = 0; i < 3; i++) {
            System.gc();
        }
    }

    private static long usedHeap() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }
}
