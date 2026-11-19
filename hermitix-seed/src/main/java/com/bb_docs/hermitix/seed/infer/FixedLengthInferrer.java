package com.bb_docs.hermitix.seed.infer;

import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 定长文件反推（见 docs/03 §4/§5）：列边界 + 语义猜测 + 置信度。
 *
 * <p>边界检测用「**字符类别跃变**」：把每个字节位置在所有样例行上的类别集合算出来，
 * 集合发生变化的位置即候选边界。类别分四类：空格 / 数字 / ASCII 其它 / 高位字节。
 * 这比「只看空白列」更强——相邻字段（如数字后紧跟汉字）没有空白分隔也能切开。
 * 列长取「本列起点 → 下一列起点」，因此反推出的布局可**原样重现**样例。
 *
 * <p>结果仍是启发式，低置信度项需人工确认。
 */
public final class FixedLengthInferrer {

    public record Inference(Charset encoding, int width, List<ColumnGuess> columns) {
        public Inference {
            columns = List.copyOf(columns);
        }

        /** 仅物理列（供生成/预览）。 */
        public List<ColumnSpec> layout() {
            return columns.stream().map(ColumnGuess::column).toList();
        }
    }

    private static final DateTimeFormatter YYYYMMDD =
            DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT);

    private static final int[] ID_WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
    private static final char[] ID_CHECKS = "10X98765432".toCharArray();

    private FixedLengthInferrer() {
    }

    public static Inference infer(Path file) {
        SampleReader.Sample sample = SampleReader.read(file);
        List<byte[]> lines = sample.rawLines();
        Charset cs = sample.encoding();
        int width = sample.byteWidth();

        List<Integer> starts = detectStarts(lines, width);
        if (starts.isEmpty()) {
            throw new IllegalArgumentException("样例全为空白，无法反推列");
        }

        List<ColumnGuess> guesses = new ArrayList<>(starts.size());
        Map<String, Integer> nameCount = new HashMap<>();
        for (int i = 0; i < starts.size(); i++) {
            int at = starts.get(i);
            int end = i + 1 < starts.size() ? starts.get(i + 1) : width;
            int len = end - at;
            ColumnGuess guess = profile(lines, cs, at, len);
            String name = uniqueName(guess.semantic(), nameCount);
            ColumnSpec renamed = new ColumnSpec(name, guess.column().at(), guess.column().len(),
                    guess.column().align(), guess.column().pad(), guess.column().format(),
                    guess.column().impliedScale());
            guesses.add(new ColumnGuess(renamed, guess.semantic(), guess.confidence(),
                    guess.generator(), guess.params(), guess.note()));
        }
        return new Inference(cs, width, guesses);
    }

    /**
     * 列边界检测：多条线索投票（见 docs/03 §4.1），而不是「字符类别一变就切」。
     *
     * <p>早先只有一条线索「相邻位类别不同即边界」，那会把**字母+数字混合的编号列**
     * 从中间劈开：{@code OD000001} 的 {@code OD}（ASCII 字母）与 {@code 000001}（数字）
     * 之间类别确实变了，但它是**同一列内部**的变化，结果是反推出的布局直接错位。
     *
     * <p>现在按可信度分成两类跃变：
     * <ul>
     *   <li><b>可信边界</b>：与「填充/分隔」有关的跃变——空格区 ↔ 内容区、多字节字符 ↔ ASCII。
     *       这些几乎只出现在字段与字段之间；</li>
     *   <li><b>弱边界</b>：数字 ↔ 其它 ASCII（如 {@code OD|000001}、{@code ABCD|1234}）。
     *       两种情形都存在，本身无法判定，故**不单独构成边界**。</li>
     * </ul>
     * 弱跃变处若同时出现「填充符号切换」（一侧全空格、另一侧全 0）才升格为边界——
     * 那是 {@code 说明|数量}（左对齐空填充接右对齐 0 填充）的典型形态。
     */
    private static List<Integer> detectStarts(List<byte[]> lines, int width) {
        int[] mask = new int[width];
        boolean[] allSpace = new boolean[width];
        boolean[] stable = new boolean[width];
        for (int p = 0; p < width; p++) {
            boolean space = true;
            int bits = 0;
            for (byte[] line : lines) {
                int cls = cls(line[p]);
                bits |= 1 << cls;
                if (cls != SPACE) {
                    space = false;
                }
            }
            mask[p] = bits;
            allSpace[p] = space;
            // 只有「所有样例行在这一位都是同一类别」才算稳定
            stable[p] = Integer.bitCount(bits) == 1;
        }

        List<Integer> starts = new ArrayList<>();
        for (int p = 0; p < width; p++) {
            if (allSpace[p]) {
                continue;   // 填充区不是列起点
            }
            if (p == 0) {
                starts.add(p);
                continue;
            }
            if (!stable[p] || !stable[p - 1] || mask[p] == mask[p - 1]) {
                continue;   // 两侧不稳定，或类别没变——不是边界
            }
            if (strongBoundary(mask[p - 1], mask[p])) {
                starts.add(p);
                continue;
            }
            // 弱跃变（数字 ↔ 其它 ASCII）：本段若行行相同，说明它是同一列的字母前缀，不切
            int from = starts.isEmpty() ? 0 : starts.get(starts.size() - 1);
            if (!segmentConstantAcrossRows(lines, from, p)) {
                starts.add(p);
            }
        }
        return starts;
    }

    /**
     * 强边界：涉及「填充/分隔」或多字节字符 ↔ ASCII 的跃变。
     *
     * <p>数字 ↔ 其它 ASCII 是**弱跃变**（{@code OD|000001} 与 {@code ABC|123}  byte 层面
     * 一模一样），单凭类别无法判定，故此处不算，交给 {@link #segmentConstantAcrossRows} 再定。
     */
    private static boolean strongBoundary(int before, int after) {
        boolean weakPair = (before == 1 << DIGIT && after == 1 << ASCII_OTHER)
                || (before == 1 << ASCII_OTHER && after == 1 << DIGIT);
        if (weakPair) {
            return false;
        }
        return before == 1 << SPACE || after == 1 << SPACE
                || before == 1 << HIGH || after == 1 << HIGH;
    }

    /**
     * 弱跃变处，本段（上一个边界到当前位置）在所有样例行里是否**逐字节相同**。
     *
     * <p>这是区分「{@code OD000001} 这种字母前缀 + 序号的**单个**字段」和
     * 「{@code ABCDEF|1234} 这种真的两个字段」的关键：前者左段 {@code OD} 行行相同，
     * 后者 {@code ABCDEF}/{@code GHIJKL}/{@code MNOPQR} 行行不同。
     *
     * <p>恒定 → 判定为同一列的前缀，不切；会变 → 维持边界。
     */
    private static boolean segmentConstantAcrossRows(List<byte[]> lines, int from, int to) {
        if (to <= from) {
            return false;
        }
        byte[] first = lines.get(0);
        for (int i = 1; i < lines.size(); i++) {
            byte[] other = lines.get(i);
            for (int p = from; p < to; p++) {
                if (first[p] != other[p]) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 单列画像：猜测对齐/填充 + 语义 + 建议生成器。 */
    private static ColumnGuess profile(List<byte[]> lines, Charset cs, int at, int len) {
        List<String> values = new ArrayList<>(lines.size());
        for (byte[] line : lines) {
            values.add(new String(line, at, len, cs).strip());
        }
        boolean allDigits = values.stream().allMatch(v -> !v.isEmpty()
                && v.chars().allMatch(Character::isDigit));
        boolean startsWithZero = lines.stream().allMatch(l -> l[at] == '0');
        // 语义判断应基于「去掉填充后的值长度」，而非列宽（列宽含尾部填充空格）
        boolean sameLen = values.stream().mapToInt(String::length).distinct().count() == 1;
        int valueLen = sameLen ? values.get(0).length() : -1;

        ColumnSpec.Align align = allDigits && startsWithZero
                ? ColumnSpec.Align.RIGHT : ColumnSpec.Align.LEFT;
        char pad = align == ColumnSpec.Align.RIGHT ? '0' : ' ';
        ColumnSpec id = new ColumnSpec("?", at, len, align, pad, null, 0);

        if (valueLen == 8 && allDigits && values.stream().allMatch(FixedLengthInferrer::isYyyyMmdd)) {
            double confidence = values.stream().distinct().count() >= 2 ? 0.9 : 0.6;
            return new ColumnGuess(id, "日期", confidence, "date", ", format: \"yyyyMMdd\"", "");
        }
        if (valueLen == 18 && values.stream().allMatch(FixedLengthInferrer::isValidIdCard)) {
            return new ColumnGuess(id, "证件号", 0.95, "idcard", "", "");
        }
        if (valueLen == 11 && allDigits && values.stream().allMatch(v -> v.matches("1[3-9]\\d{9}"))) {
            return new ColumnGuess(id, "手机号", 0.85, "phone", "", "");
        }
        if (values.stream().allMatch(v -> v.matches("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"))) {
            return new ColumnGuess(id, "邮箱", 0.9, "email", "", "");
        }
        if (allDigits && align == ColumnSpec.Align.RIGHT) {
            return new ColumnGuess(id, "数字", 0.6, "int",
                    ", min: 0, max: " + maxFor(len),
                    "疑似金额或编号，隐含小数位/语义待确认");
        }
        return new ColumnGuess(id, "文本", 0.4, "str", "", "");
    }

    private static String uniqueName(String base, Map<String, Integer> counts) {
        int n = counts.merge(base, 1, Integer::sum);
        return n == 1 ? base : base + n;
    }

    private static boolean isYyyyMmdd(String v) {
        try {
            LocalDate.parse(v, YYYYMMDD);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isValidIdCard(String v) {
        int sum = 0;
        for (int i = 0; i < 17; i++) {
            sum += (v.charAt(i) - '0') * ID_WEIGHTS[i];
        }
        return ID_CHECKS[sum % 11] == v.charAt(17);
    }

    private static String maxFor(int len) {
        return len >= 19 ? String.valueOf(Long.MAX_VALUE)
                : String.valueOf((long) Math.pow(10, len) - 1);
    }

    private static final int SPACE = 0;
    private static final int DIGIT = 1;
    private static final int ASCII_OTHER = 2;
    private static final int HIGH = 3;

    private static int cls(byte b) {
        int v = b & 0xFF;
        if (v == 0x20) {
            return SPACE;
        }
        if (v >= '0' && v <= '9') {
            return DIGIT;
        }
        if (v >= 0x21 && v <= 0x7E) {
            return ASCII_OTHER;
        }
        return HIGH;
    }
}
