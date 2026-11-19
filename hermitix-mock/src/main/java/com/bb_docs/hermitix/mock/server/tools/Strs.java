package com.bb_docs.hermitix.mock.server.tools;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 字符串工具（脚本 {@code request.tools.str}）：补位 / 截取 / 分割 / 替换 / 正则 / 判空。
 *
 * <p>底层用 **commons-lang3 的 {@link StringUtils}**（空值安全、久经考验），
 * 在其上补银行报文高频的几个形态（定长补位、按位取子串、正则全量匹配）。
 *
 * <p>与既有 {@code server/base/StrUtils} 的关系：本类是**脚本门面层**，
 * 面向脚本作者的可读 API；通用逻辑仍走 lang3，不重复造。
 */
public final class Strs {

    public Strs() {
    }

    /** 空或 null（{@code null}/{@code ""}/{@code "  "} 均为 true）。 */
    public boolean isBlank(String s) {
        return StringUtils.isBlank(s);
    }

    /** 非空。 */
    public boolean isNotBlank(String s) {
        return StringUtils.isNotBlank(s);
    }

    /** 左补位到指定宽度（已是目标宽度或更长则原样返回）。{@code padLeft("7",3,"0")} → {@code "007"}。 */
    public String padLeft(String s, int width, String pad) {
        return StringUtils.leftPad(s == null ? "" : s, width, pad == null ? " " : pad);
    }

    /** 右补位。{@code padRight("A",3," ")} → {@code "A  "}。 */
    public String padRight(String s, int width, String pad) {
        return StringUtils.rightPad(s == null ? "" : s, width, pad == null ? " " : pad);
    }

    /** 补零到宽度（数字域常用）。 */
    public String zeroPad(String s, int width) {
        return padLeft(s, width, "0");
    }

    /** 截取到最大长度（超出则截断，不抛异常）。 */
    public String truncate(String s, int maxLength) {
        return StringUtils.truncate(s == null ? "" : s, Math.max(0, maxLength));
    }

    /** 按位取子串（**左起从 1 计**，银行域定义常用「第 1 位到第 6 位」）。 */
    public String substring(String s, int from, int to) {
        String v = s == null ? "" : s;
        int f = Math.max(1, from) - 1;
        int t = Math.min(v.length(), to);
        if (f >= v.length() || f >= t) {
            return "";
        }
        return v.substring(f, t);
    }

    /** 按分隔符切成列表（不丢空项；{@code "a,,b"} → 3 项）。 */
    public List<String> split(String s, String delimiter) {
        if (s == null) {
            return List.of();
        }
        return new ArrayList<>(Arrays.asList(s.split(Pattern.quote(delimiter), -1)));
    }

    /** 用分隔符拼接。 */
    public String join(List<String> parts, String delimiter) {
        return parts == null ? "" : StringUtils.join(parts, delimiter);
    }

    /** 替换全部字面量（非正则）。 */
    public String replace(String s, String search, String replacement) {
        return StringUtils.replace(s == null ? "" : s, search, replacement == null ? "" : replacement);
    }

    /** 正则替换全部（{@code $1} 可引用组）。 */
    public String regexReplace(String s, String regex, String replacement) {
        return (s == null ? "" : s).replaceAll(regex, replacement == null ? "" : replacement);
    }

    /** 正则查找首个匹配；无匹配返回 null。 */
    public String regexFind(String s, String regex) {
        Matcher m = Pattern.compile(regex).matcher(s == null ? "" : s);
        return m.find() ? m.group() : null;
    }

    /** 正则查找全部匹配（用于报文里抽多个字段）。 */
    public List<String> regexFindAll(String s, String regex) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile(regex).matcher(s == null ? "" : s);
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    /** 正则查找首个匹配的第 group 组；无匹配返回 null。 */
    public String regexGroup(String s, String regex, int group) {
        Matcher m = Pattern.compile(regex).matcher(s == null ? "" : s);
        return m.find() ? m.group(group) : null;
    }

    /** 是否整个串匹配（{@code matches} 语义，与 {@code regexFind} 的"包含"不同）。 */
    public boolean regexMatches(String s, String regex) {
        return (s == null ? "" : s).matches(regex);
    }

    /** 去首尾空白。 */
    public String trim(String s) {
        return StringUtils.trimToEmpty(s);
    }

    /** 去**所有**空白（含中间）——报文拼接常需要。 */
    public String removeWhitespace(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "");
    }

    /** 大写。 */
    public String upper(String s) {
        return s == null ? "" : s.toUpperCase(java.util.Locale.ROOT);
    }

    /** 小写。 */
    public String lower(String s) {
        return s == null ? "" : s.toLowerCase(java.util.Locale.ROOT);
    }

    /** 重复 n 次。 */
    public String repeat(String s, int times) {
        return StringUtils.repeat(s == null ? "" : s, Math.max(0, times));
    }

    /** 反转。 */
    public String reverse(String s) {
        return StringUtils.reverse(s == null ? "" : s);
    }
}
