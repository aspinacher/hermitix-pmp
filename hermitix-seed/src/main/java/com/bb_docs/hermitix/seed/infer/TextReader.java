package com.bb_docs.hermitix.seed.infer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 读文本样例（分隔文件等，不要求定长）：探测编码并按行切分（见 docs/03 §3）。 */
public final class TextReader {

    public record Text(Charset encoding, List<String> lines) {
        public Text {
            lines = List.copyOf(lines);
        }
    }

    private static final List<Charset> CANDIDATES = List.of(
            StandardCharsets.UTF_8,
            Charset.forName("GBK"),
            Charset.forName("GB18030"),
            StandardCharsets.ISO_8859_1);

    private TextReader() {
    }

    public record Raw(Charset encoding, String text) {
    }

    public static Raw readRaw(Path file) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取样例文件：" + file, e);
        }
        return readRaw(bytes);
    }

    /**
     * 按字节探测编码（不给路径的场合用：zip 内的条目、HTTP 响应体……）。
     *
     * <p>与 {@link #readRaw(Path)} 共用同一套候选与判据，只是输入从文件变成字节——
     * 判据只有一份，才不会出现「同一种坏字节在文件里报错、在 zip 里静默变乱码」。
     */
    public static Raw readRaw(byte[] raw) {
        byte[] bytes = stripBom(raw);
        for (Charset cs : CANDIDATES) {
            String text = decode(bytes, cs);
            if (text != null) {
                return new Raw(cs, text);
            }
        }
        throw new IllegalArgumentException("无法识别样例编码（已尝试 UTF-8/GBK/GB18030/ISO-8859-1）");
    }

    public static Text read(Path file) {
        Raw raw = readRaw(file);
        return new Text(raw.encoding(), lines(raw.text()));
    }

    /**
     * 按 **CSV 记录**分行：引号内的换行不算记录边界。
     *
     * <p>Excel 导出的 CSV 常有「备注」列含换行，那种单元格在 RFC 4180 里是合法的。
     * 若按物理换行切，一条记录被切成几段，各段字段数不一致，于是
     * {@code detectDelimiter} 认为逗号「不 consistent」而整文件拒判——
     * 实测连最普通的逗号分隔都会被报成「无法识别分隔符」。
     *
     * <p>定长文件**不能**用这个：那里的每一行都必须严格等宽，引号没有特殊含义。
     */
    public static List<String> csvRecords(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        current.append('"').append('"');
                        i++;
                    } else {
                        inQuotes = false;
                        current.append(c);
                    }
                } else {
                    current.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
                current.append(c);
            } else if (c == '\r' || c == '\n') {
                // CRLF 记一次边界；单独的 \r 或 \n 也记
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                out.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty()) {
            out.add(current.toString());
        }
        return out;
    }

    private static String decode(byte[] bytes, Charset cs) {
        try {
            return cs.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    private static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        for (String line : text.split("\r\n|\n|\r", -1)) {
            if (!line.isEmpty()) {
                out.add(line);
            }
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
}
