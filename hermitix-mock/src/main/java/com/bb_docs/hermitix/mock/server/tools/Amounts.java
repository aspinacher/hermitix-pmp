package com.bb_docs.hermitix.mock.server.tools;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * 金额工具（脚本 {@code request.tools.amount}）：元↔分转换、金额大写、定长补零。
 *
 * <p><b>为什么自实现</b>：这是**银行报文的领域语义**，没有通用库——
 * 「金额大写」（壹佰贰拾叁元肆角伍分）的规则（节位零、万字/亿字省略）必须按中文习惯实现。
 * 元↔分用 {@link BigDecimal}（**不用 double**：{@code 0.1+0.2} 的浮点误差在金额上是缺陷）。
 */
public final class Amounts {

    private static final String[] DIGITS = {"零", "壹", "贰", "叁", "肆", "伍", "陆", "柒", "捌", "玖"};
    private static final String[] SECTION_UNITS = {"", "万", "亿", "万亿"};
    private static final String[] POS_UNITS = {"", "拾", "佰", "仟"};

    public Amounts() {
    }

    /** 元（字符串）→ 分；四舍五入到分。{@code "1234.56"} → {@code 123456}。 */
    public long toFen(String yuan) {
        return new BigDecimal(yuan.trim()).movePointRight(2)
            .setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /** 分 → 元（字符串，保留两位）。{@code 123456} → {@code "1234.56"}。 */
    public String toYuan(long fen) {
        return BigDecimal.valueOf(fen, 2).toPlainString();
    }

    /** 分 → 元并补齐到指定宽度（左补零；银行定长金额域）。宽度不足则不截断。 */
    public String toYuanFixed(long fen, int width) {
        return padLeft(toYuan(fen), width, '0');
    }

    /** 分 → 元并补齐到指定宽度，**去掉小数点**（如 12 位金额域常无小数点）。 */
    public String toFenFixed(long fen, int width) {
        return padLeft(Long.toString(fen), width, '0');
    }

    /** 金额（元，字符串）→ 中文大写。{@code "1234.56"} → {@code 壹仟贰佰叁拾肆元伍角陆分}。 */
    public String toChinese(String yuan) {
        return toChineseFen(toFen(yuan));
    }

    /** 金额（分）→ 中文大写。 */
    public String toChineseFen(long fen) {
        boolean negative = fen < 0;
        long abs = Math.abs(fen);
        String body;
        if (abs == 0) {
            body = "零元整";
        } else {
            long yuanPart = abs / 100;
            long jiaoFen = abs % 100;
            StringBuilder sb = new StringBuilder();
            if (yuanPart > 0) {
                sb.append(integerToChinese(yuanPart)).append("元");
            }
            long jiao = jiaoFen / 10;
            long f = jiaoFen % 10;
            if (jiao == 0 && f == 0) {
                sb.append("整");
            } else {
                if (jiao > 0) {
                    sb.append(DIGITS[(int) jiao]).append("角");
                } else if (yuanPart > 0) {
                    sb.append("零");        // 壹元零伍分
                }
                if (f > 0) {
                    sb.append(DIGITS[(int) f]).append("分");
                }
            }
            body = sb.toString();
        }
        return negative ? "负" + body : body;
    }

    /** 元（字符串）四舍五入到指定小数位，返回字符串。 */
    public String round(String yuan, int scale) {
        return new BigDecimal(yuan.trim()).setScale(scale, RoundingMode.HALF_UP).toPlainString();
    }

    /** 金额除法（元口径，保留 scale 位，四舍五入）——如分摊、折扣。 */
    public String divide(String yuan, String divisor, int scale) {
        return new BigDecimal(yuan.trim())
            .divide(new BigDecimal(divisor.trim()), scale, RoundingMode.HALF_UP).toPlainString();
    }

    /** 金额相加（元口径，保留两位）。 */
    public String add(String a, String b) {
        return new BigDecimal(a.trim()).add(new BigDecimal(b.trim()))
            .setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** 金额比较：a&gt;b 返回 1，相等 0，a&lt;b 返回 -1（按元口径）。 */
    public int compare(String a, String b) {
        return new BigDecimal(a.trim()).compareTo(new BigDecimal(b.trim()));
    }

    // ===== 整数转中文（内部） =====

    static String integerToChinese(long n) {
        if (n == 0) {
            return DIGITS[0];
        }
        List<Integer> parts = new ArrayList<>();     // 低位在前，每节 4 位
        long x = n;
        while (x > 0) {
            parts.add((int) (x % 10000));
            x /= 10000;
        }
        StringBuilder sb = new StringBuilder();
        for (int gi = parts.size() - 1; gi >= 0; gi--) {
            int part = parts.get(gi);
            if (part == 0) {
                // 整节为零：前面已有内容且更低节还有非零 → 补一个零（万/亿本身不发音）
                if (sb.length() > 0 && !endsWithZero(sb) && hasNonZero(parts, gi - 1)) {
                    sb.append("零");
                }
                continue;
            }
            // 非首节、且本节高位不足 4 位 → 补零（壹万零壹）
            if (sb.length() > 0 && part < 1000 && !endsWithZero(sb)) {
                sb.append("零");
            }
            sb.append(sectionToChinese(part)).append(SECTION_UNITS[gi]);
        }
        return sb.toString();
    }

    private static String sectionToChinese(int part) {
        StringBuilder sb = new StringBuilder();
        String s = String.format("%04d", part);
        boolean pendingZero = false;
        for (int i = 0; i < 4; i++) {
            int digit = s.charAt(i) - '0';
            int pos = 3 - i;
            if (digit == 0) {
                pendingZero = true;
            } else {
                if (pendingZero && sb.length() > 0) {
                    sb.append("零");
                }
                pendingZero = false;
                sb.append(DIGITS[digit]).append(POS_UNITS[pos]);
            }
        }
        return sb.toString();
    }

    private static boolean endsWithZero(StringBuilder sb) {
        return sb.length() > 0 && sb.charAt(sb.length() - 1) == '零';
    }

    private static boolean hasNonZero(List<Integer> parts, int fromIndexInclusive) {
        for (int i = fromIndexInclusive; i >= 0; i--) {
            if (parts.get(i) != 0) {
                return true;
            }
        }
        return false;
    }

    private static String padLeft(String s, int width, char pad) {
        if (s.length() >= width) {
            return s;
        }
        StringBuilder sb = new StringBuilder(width);
        for (int i = s.length(); i < width; i++) {
            sb.append(pad);
        }
        return sb.append(s).toString();
    }
}
