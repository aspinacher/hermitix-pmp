package com.bb_docs.hermitix.seed.infer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 读样例文件：探测编码、按**字节**切行（见 docs/03 §3）。
 *
 * <p>编码探测策略：优先 UTF-8（校验最严，能通过基本就是 UTF-8），
 * 其次 GBK / GB18030，最后 ISO-8859-1 兜底；同时要求各行**字节长度一致**（定长特征）。
 */
public final class SampleReader {

    /** 反推只用前若干行做样本；再多对结论无益，只是白占内存（见 {@link #read}）。 */
    private static final int MAX_SAMPLE_LINES = 200;

    public record Sample(Charset encoding, List<byte[]> rawLines, List<String> lines, int byteWidth) {
        public Sample {
            rawLines = List.copyOf(rawLines);
            lines = List.copyOf(lines);
        }
    }

    private static final List<Charset> CANDIDATES = List.of(
            StandardCharsets.UTF_8,
            Charset.forName("GBK"),
            Charset.forName("GB18030"),
            StandardCharsets.ISO_8859_1);

    private SampleReader() {
    }

    /**
     * 读样例并探测编码（见 docs/03 §3）。
     *
     * <p>**只读前 {@value #MAX_SAMPLE_LINES} 行做样本**：反推只需要「足够多样本」判断列边界
     * 与类型，不需要整个文件。早先用 {@code readAllBytes} 读全文件、并同时持有全部原始行与
     * 解码行，实测 **5 MB 样例要占 74 MB 堆**（约 14 倍放大），在 32 MB 堆下直接 OOM；
     * 而银行/政务的定长样例动辄数百 MB，默认堆也撑不住。
     *
     * <p>定长判定仍要扫**全文件**（「每行字节数一致」是强特征，只看前若干行会漏掉后段变长的
     * 文件），但那是流式逐行**计数**、不驻留任何行。
     */
    public static Sample read(Path file) {
        List<byte[]> rawLines = sampleLines(file);
        if (rawLines.size() < 2) {
            throw new IllegalArgumentException(
                    "样例至少需要 2 行才能反推布局（当前 " + rawLines.size()
                            + " 行；若文件无换行符，需另行提供记录长度）");
        }
        int width = rawLines.get(0).length;
        if (rawLines.stream().mapToInt(l -> l.length).distinct().count() != 1) {
            throw new IllegalArgumentException("样例各行字节长度不一致，不是定长文件");
        }
        requireUniformWidth(file, width);

        for (Charset cs : CANDIDATES) {
            List<String> decoded = decodeAll(rawLines, cs);
            if (decoded != null) {
                return new Sample(cs, rawLines, decoded, width);
            }
        }
        throw new IllegalArgumentException(
                "无法识别样例编码（已尝试 UTF-8/GBK/GB18030/ISO-8859-1）");
    }

    /**
     * 流式取前 {@value #MAX_SAMPLE_LINES} 行（按字节切行，与 {@link #splitLines} 同一规则）。
     *
     * <p>不读整个文件：边读边切，够行数即停。首行之前的 BOM 由 {@link #stripBom} 去掉。
     */
    private static List<byte[]> sampleLines(Path file) {
        List<byte[]> lines = new ArrayList<>(Math.min(MAX_SAMPLE_LINES, 64));
        try (var in = Files.newInputStream(file)) {
            byte[] carry = new byte[0];
            boolean atStart = true;
            byte[] buf = new byte[8192];
            int read;
            while (lines.size() < MAX_SAMPLE_LINES && (read = in.read(buf)) > 0) {
                byte[] chunk = concat(carry, java.util.Arrays.copyOf(buf, read));
                if (atStart) {
                    chunk = stripBom(chunk);
                    atStart = false;
                }
                if (chunk.length == 0) {
                    continue;
                }
                boolean endsWithNewline = chunk[chunk.length - 1] == '\n';
                List<byte[]> parts = splitLines(chunk);
                // 末段可能是不完整的行：除非流到此结束，否则留给下一块拼起来
                int complete = endsWithNewline ? parts.size() : Math.max(0, parts.size() - 1);
                for (int i = 0; i < complete && lines.size() < MAX_SAMPLE_LINES; i++) {
                    lines.add(parts.get(i));
                }
                carry = endsWithNewline || parts.isEmpty()
                        ? new byte[0]
                        : parts.get(parts.size() - 1);
            }
            // 文件末尾不成行的一段也算一行
            if (carry.length > 0 && lines.size() < MAX_SAMPLE_LINES) {
                lines.add(carry);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取样例文件：" + file, e);
        }
        return lines;
    }

    /**
     * 流式核对**整个文件**每行字节数都等于 {@code expected}；不一致即报错。
     *
     * <p>**只累计长度、不物化行对象**：百万行文件若每行都 new 一个 byte[]，
     * 堆增量会随行数暴涨（实测 200 万行白造 100+ MB）——那比原问题好不了多少。
     * 所以这里跨块只维护一个「当前行长」计数器。
     */
    private static void requireUniformWidth(Path file, int expected) {
        try (var in = Files.newInputStream(file)) {
            byte[] buf = new byte[8192];
            long lineNo = 0;
            int len = 0;
            boolean atFileStart = true;
            int toSkip = 0;            // UTF-8 BOM 的 3 字节
            int read;
            byte prev = 0;
            while ((read = in.read(buf)) > 0) {
                for (int k = 0; k < read; k++) {
                    if (atFileStart && toSkip == 0 && k == 0 && read >= 3
                            && (buf[0] & 0xFF) == 0xEF && (buf[1] & 0xFF) == 0xBB
                            && (buf[2] & 0xFF) == 0xBF) {
                        toSkip = 2;    // 跳过已确认的前 3 字节中的后 2 个
                        atFileStart = false;
                        continue;
                    }
                    if (toSkip > 0) {
                        toSkip--;
                        continue;
                    }
                    byte b = buf[k];
                    if (b == '\n') {
                        lineNo++;
                        // 与 splitLines 一致：\r\n 的 \r 不计入行长
                        checkLen(len - (prev == '\r' ? 1 : 0), expected, lineNo);
                        len = 0;
                    } else {
                        len++;
                    }
                    prev = b;
                }
                atFileStart = false;
            }
            if (len > 0) {
                lineNo++;
                checkLen(len, expected, lineNo);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取样例文件：" + file, e);
        }
    }

    private static void checkLen(int len, int expected, long lineNo) {
        if (len != expected) {
            throw new IllegalArgumentException("样例各行字节长度不一致，不是定长文件（第 " + lineNo
                    + " 行 " + len + " 字节，首行 " + expected + " 字节）");
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        if (a.length == 0) {
            return b;
        }
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /** 用严格解码器逐行解码；任一行解码失败返回 {@code null}。 */
    private static List<String> decodeAll(List<byte[]> rawLines, Charset cs) {
        CharsetDecoder decoder = cs.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        List<String> out = new ArrayList<>(rawLines.size());
        for (byte[] line : rawLines) {
            try {
                out.add(decoder.decode(ByteBuffer.wrap(line)).toString());
            } catch (CharacterCodingException e) {
                return null;
            }
            decoder.reset();
        }
        return out;
    }

    private static byte[] stripBom(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) {
            return Arrays.copyOfRange(bytes, 3, bytes.length);
        }
        return bytes;
    }

    /** 按 {@code \n}（自动吞掉前面的 {@code \r}）切分字节；丢弃末尾空段。 */
    static List<byte[]> splitLines(byte[] bytes) {
        List<byte[]> lines = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] == '\n') {
                int end = i;
                if (end > start && bytes[end - 1] == '\r') {
                    end--;
                }
                lines.add(Arrays.copyOfRange(bytes, start, end));
                start = i + 1;
            }
        }
        if (start < bytes.length) {
            lines.add(Arrays.copyOfRange(bytes, start, bytes.length));
        }
        return lines;
    }
}
