package com.bb_docs.hermitix.seed.web;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** JSON 序列化的边界：控制字符必须转义，否则响应体不是合法 JSON。 */
class JsonTest {

    @Test
    void escapesCommonSpecials() {
        assertEquals("{\"a\":\"x\\\"y\"}", Json.of(Map.of("a", "x\"y")));
        assertEquals("{\"a\":\"x\\\\y\"}", Json.of(Map.of("a", "x\\y")));
    }

    @Test
    void escapesBackspaceAndFormFeed() {
        assertEquals("{\"a\":\"x\\by\"}", Json.of(Map.of("a", "x\by")));
        assertEquals("{\"a\":\"x\\fy\"}", Json.of(Map.of("a", "x\fy")));
    }

    /** 其余 C0 控制字符（如 0x01、0x08、0x1F）走 \\uXXXX——曾经会原样输出导致 JSON 非法。 */
    @Test
    void escapesRemainingControlChars() {
        assertEquals("{\"a\":\"x\\u0001y\"}", Json.of(Map.of("a", "x\u0001y")));
        assertEquals("{\"a\":\"x\\u001fy\"}", Json.of(Map.of("a", "x\u001Fy")));
    }

    @Test
    void emitsNoRawControlChars() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("note", "带\u0001控\u0008制\u001F字符");
        String json = Json.of(map);
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            assertFalse(c < 0x20, "第 " + i + " 个字符是裸控制字符 0x"
                    + Integer.toHexString(c) + "，输出不是合法 JSON：" + json);
        }
    }

    @Test
    void keepsChineseAndNewlineReadable() {
        assertEquals("{\"a\":\"中\\n文\"}", Json.of(Map.of("a", "中\n文")));
    }
}
