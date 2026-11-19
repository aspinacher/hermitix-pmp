package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.text.DecimalFormat;

/** 定长单元格渲染：按目标编码的字节宽度填充 / 安全截断（见 docs/12 §3）。 */
final class Cells {

    private Cells() {
    }

    /**
     * 取填充字符；未指定时按对齐给默认值。
     *
     * <p>必须是**恰好一个字符**。{@code charAt(0)} 那种写法有两个问题：写成 {@code "xy"}
     * 会**静默只取 'x'**（用户以为填的是 xy，实际是 x）；写成空串则抛裸的
     * {@code StringIndexOutOfBoundsException}，报错里看不出是哪个配置项。
     */
    static char padOf(Object raw, ColumnSpec.Align align) {
        if (raw == null) {
            return align == ColumnSpec.Align.RIGHT ? '0' : ' ';
        }
        String s = String.valueOf(raw);
        if (s.length() != 1) {
            throw new IllegalArgumentException(
                    "pad 必须恰好一个字符，当前为 [" + s + "]（长度 " + s.length() + "）");
        }
        return s.charAt(0);
    }

    /**
     * 把文本渲染成恰好 len 字节的单元格（超宽在字符边界截断，不足按对齐填充）。
     *
     * <p>渲染前先查一遍**目标编码能不能表示每个字符**：{@code String.getBytes}
     * 遇不到位的字符默认替换成 `?`，于是定长文件里静静躺着一个本不属于数据的
     * 问号——用户会以为库里真是这个值。宁可明确报错（见 docs/26 §25）。
     */
    static byte[] render(String text, int len, ColumnSpec.Align align, char pad, Charset cs) {
        String s = text == null ? "" : text;
        requireEncodable(s, cs);
        byte[] raw = s.getBytes(cs);
        if (raw.length > len) {
            raw = truncate(s, len, cs);
        }
        int padCount = len - raw.length;
        byte[] out = new byte[len];
        if (align == ColumnSpec.Align.RIGHT) {
            fill(out, 0, pad, padCount, cs);
            System.arraycopy(raw, 0, out, padCount, raw.length);
        } else {
            System.arraycopy(raw, 0, out, 0, raw.length);
            fill(out, raw.length, pad, padCount, cs);
        }
        return out;
    }

    /**
     * 逐字符查可编码性，指出第一个装不下的字符与目标编码。
     *
     * <p>用 {@code Encoder.canEncode} 而不是先 {@code getBytes} 再看有没有 `?`：
     * 后者分不清"数据里真有问号"与"问号是替换出来的」。
     */
    private static void requireEncodable(String s, Charset cs) {
        var encoder = cs.newEncoder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c)) {
                int cp = s.codePointAt(i);
                if (!encoder.canEncode((CharSequence) new String(Character.toChars(cp)))) {
                    throw new IllegalArgumentException(
                            "字符 U+" + String.format("%04X", cp) + " 无法用输出编码 "
                                    + cs + " 表示（请更换 encoding，或改用可表示的字符）");
                }
                i++;                          // 跳过低位代理
                continue;
            }
            if (!encoder.canEncode(String.valueOf(c))) {
                throw new IllegalArgumentException(
                        "字符 U+" + String.format("%04X", (int) c) + " 无法用输出编码 "
                                + cs + " 表示（请更换 encoding，或改用可表示的字符）");
            }
        }
    }

    /** 金额序列化：隐含小数点 &gt; 0 时输出无小数点数字；否则用格式或原样。 */
    static String decimal(BigDecimal bd, String format, int impliedScale) {
        if (impliedScale > 0) {
            return bd.setScale(impliedScale, RoundingMode.HALF_UP).movePointRight(impliedScale)
                    .toBigInteger().toString();
        }
        if (format != null) {
            return new DecimalFormat(format).format(bd);
        }
        return bd.toPlainString();
    }

    /**
     * 填充：把 pad 重复写满 count 字节。
     *
     * <p>**多字节填充字符要按字符排，不能按字节循环**。早先 {@code one[i % one.length]}
     * 在剩余字节数为奇数时会把一个多字节字符的**首字节**落在末尾——
     * 实测全角零 '０'（GBK: A3 B0）补 5 字节得到 {@code A3 B0 A3 B0 A3}，
     * 解码成 {@code ００�}：最后是个**替换字符**，定长文件因此损坏。
     *
     * <p>做法：能放几个完整字符就放几个；剩下的零头若放不下一个完整字符，
     * 单字节 pad 直接补，多字节 pad 则**明确报错**让用户改列宽或 pad——
     * 而不是悄悄产出带替换字符的定长行。
     */
    private static void fill(byte[] target, int offset, char pad, int count, Charset cs) {
        if (count <= 0) {
            return;
        }
        byte[] one = String.valueOf(pad).getBytes(cs);
        int i = 0;
        for (; i + one.length <= count; i += one.length) {
            System.arraycopy(one, 0, target, offset + i, one.length);
        }
        int rest = count - i;
        if (rest > 0) {
            if (one.length == 1) {
                target[offset + i] = one[0];
                return;
            }
            // 多字节 pad 遇上零头：宁可明确失败，也不产出带替换字符的定长行
            throw new IllegalArgumentException(
                    "填充字符 '" + pad + "' 占 " + one.length + " 字节，无法填满剩余 " + rest
                            + " 字节（列宽与填充字符字节数不匹配）。请调整列宽，或改用单字节填充字符");
        }
    }

    /**
     * 在字符边界上截断：取最长前缀使其编码后不超过 max 字节（见 docs/12 §3.2）。
     *
     * <p>**必须按码点边界二分，不能按 char 下标**。早先按 {@code String.length()} 二分，
     * 于是 {@code mid} 可能落在代理对中间：{@code "😀".substring(0, 1)} 是孤立高位代理，
     * {@code getBytes(UTF_8)} 把它编成单个 {@code '?'}（0x3F）——**恰好 1 字节、
     * 合法字符串**，于是二分判定"放得下"，`lo` 停在 1。
     * 实测 {@code len=1/2/3} 的列里都是一个字面问号，而不是整字截掉后填空白。
     *
     * <p>后果比"短一点"严重：定长文件被塞进一个本不属于数据的 {@code ?}，
     * 下游按该编码解出来是个问号字符，看起来像真有数据。emoji、CJK 扩展区
     * 这些非 BMP 字符都吃这个亏。
     *
     * <p>实现改成**按码点数推进**（备用位 → {@link String.offsetByCodePoints}），
     * 天然不切代理对；字节数仍按实际编码判定，不满足就退回上一个码点。
     * 这比在 char 二分上打补丁可靠——后者的每个边界条件都要单独想，实测我连着
     * 改错两版（先漏判、再过度收紧把完整 emoji 也丢了）。
     */
    private static byte[] truncate(String s, int max, Charset cs) {
        int cpCount = s.codePointCount(0, s.length());
        int best = 0;                        // 可容纳的最大码点数对应的 char 下标
        for (int i = 1; i <= cpCount; i++) {
            int end = s.offsetByCodePoints(0, i);
            if (s.substring(0, end).getBytes(cs).length <= max) {
                best = end;
            } else {
                break;                       // 码点数越多字节越多，后面都不可能了
            }
        }
        return s.substring(0, best).getBytes(cs);
    }
}
