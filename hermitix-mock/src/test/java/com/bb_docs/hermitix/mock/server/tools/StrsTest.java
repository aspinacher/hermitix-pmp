package com.bb_docs.hermitix.mock.server.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Strs 字符串工具的行为守卫：补位/截取/按位子串/分割/正则系列/null 安全。
 */
class StrsTest {

    private final Strs s = new Strs();

    @Test
    @DisplayName("判空：null/空/空白均 blank")
    void blankChecks() {
        assertTrue(s.isBlank(null));
        assertTrue(s.isBlank("  "));
        assertFalse(s.isNotBlank("  "));
        assertTrue(s.isNotBlank("x"));
    }

    @Test
    @DisplayName("补位：左补零/右补空格/null 归空")
    void padding() {
        assertEquals("007", s.padLeft("7", 3, "0"));
        assertEquals("7", s.padLeft("7", 1, "0"), "已达标宽度原样");
        assertEquals("A  ", s.padRight("A", 3, " "));
        assertEquals("007", s.zeroPad("7", 3));
        assertEquals("000", s.padLeft(null, 3, "0"), "null 归空串后按指定字符补");
    }

    @Test
    @DisplayName("截断与按位子串（左起 1 计、越界安全）")
    void truncateAndSubstring() {
        assertEquals("ABC", s.truncate("ABCDEF", 3));
        assertEquals("", s.truncate(null, 3));
        assertEquals("622202", s.substring("6222020000", 1, 6), "第 1-6 位");
        assertEquals("", s.substring("AB", 5, 9), "起点越界返回空");
        assertEquals("", s.substring("AB", 2, 1), "from>=to 返回空");
        assertEquals("AB", s.substring("AB", -3, 2), "from<1 钳到第 1 位(含)");
    }

    @Test
    @DisplayName("split 保留空项；join 容 null")
    void splitAndJoin() {
        assertEquals(List.of("a", "", "b"), s.split("a,,b", ","));
        assertEquals(List.of(), s.split(null, ","));
        assertEquals("a-b", s.join(List.of("a", "b"), "-"));
        assertEquals("", s.join(null, "-"));
    }

    @Test
    @DisplayName("替换：字面量与正则（$1 组引用）")
    void replaces() {
        assertEquals("a.c", s.replace("abc", "b", "."), "字面量替换非正则");
        assertEquals("a6222c", s.regexReplace("a123c", "\\d+", "6222"));
        assertEquals("123", s.regexGroup("acct=123;", "acct=(\\d+);", 1), "组引用");
    }

    @Test
    @DisplayName("正则查找：首匹配/全量/整串匹配/无匹配 null")
    void regexFinds() {
        assertEquals("123", s.regexFind("acct=123;amt=456", "\\d+"));
        assertEquals(List.of("123", "456"), s.regexFindAll("acct=123;amt=456", "\\d+"));
        assertNull(s.regexFind("abc", "\\d+"), "无匹配 null");
        assertTrue(s.regexMatches("123", "\\d+"));
        assertFalse(s.regexMatches("12a", "\\d+"), "matches 是整串语义");
    }

    @Test
    @DisplayName("trim/removeWhitespace/大小写/repeat/reverse/null 安全")
    void misc() {
        assertEquals("ab", s.trim("  ab  "));
        assertEquals("ab12", s.removeWhitespace(" a b 1 2 "));
        assertEquals("", s.removeWhitespace(null));
        assertEquals("AB", s.upper("ab"));
        assertEquals("ab", s.lower("AB"));
        assertEquals("aaa", s.repeat("a", 3));
        assertEquals("ba", s.reverse("ab"));
        assertEquals("", s.repeat(null, 3));
    }
}