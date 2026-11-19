package com.bb_docs.hermitix.orbit.perf;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 性能插件公共小工具（{@link PerfSupport}）的纯函数：事件载荷组装、数字解析、请求体取值、
 * 日志级别 / 文本 / 布尔的归一化。
 *
 * <p>这些取值函数散落在每个处理器的入参解析处，是「前端传 `"1"` 还是 `1`」这类问题的唯一点，
 * 故把各类型的组合钉住。带 ctx 的分支（存脚本版本 / 读 sys_config）由 api_smoke 覆盖。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
class PerfSupportTests {

    @Test
    void payloadSkipsNullValues() {
        Map<String, Object> payload = PerfSupport.payload("a", 1, "b", null, "c", "x");
        assertEquals(1, payload.get("a"));
        assertEquals("x", payload.get("c"));
        assertFalse(payload.containsKey("b"));
        assertTrue(PerfSupport.payload().isEmpty());
    }

    @Test
    void asIntParsesNumbersAndNumericStringsOnly() {
        assertEquals(5, PerfSupport.asInt(5));
        assertEquals(7, PerfSupport.asInt("7"));
        assertNull(PerfSupport.asInt("x"));
        assertNull(PerfSupport.asInt(null));
    }

    @Test
    void asLongAcceptsNumbersAndStrings() {
        assertEquals(9L, PerfSupport.asLong(9));
        assertEquals(-1L, PerfSupport.asLong("-1"));
        assertNull(PerfSupport.asLong("z"));
        assertNull(PerfSupport.asLong(null));
    }

    @Test
    void asDoubleAcceptsNumbersAndDecimalStrings() {
        assertEquals(2.0, PerfSupport.asDouble(2));
        assertEquals(1.5, PerfSupport.asDouble("1.5"));
        assertNull(PerfSupport.asDouble("x"));
        assertNull(PerfSupport.asDouble(null));
    }

    @Test
    void rowsKeepOnlyMapItems() {
        List<Map<String, Object>> rows = PerfSupport.rows(List.of(Map.of("a", 1), "skip", Map.of("b", 2)));
        assertEquals(2, rows.size());
        assertTrue(PerfSupport.rows("not-a-list").isEmpty());
        assertTrue(PerfSupport.rows(null).isEmpty());
    }

    @Test
    void logLevelWhitelistWithErrorFallback() {
        assertEquals("DEBUG", PerfSupport.logLevel(" debug "));
        assertEquals("ERROR", PerfSupport.logLevel("nope"));
        assertEquals("ERROR", PerfSupport.logLevel(null));
    }

    @Test
    void textFallsBackOnEmpty() {
        assertEquals("x", PerfSupport.text("x", "d"));
        assertEquals("d", PerfSupport.text("", "d"));
        assertEquals("d", PerfSupport.text(null, "d"));
    }

    @Test
    void truthyAcceptsBooleanNumberAndString() {
        assertTrue(PerfSupport.truthy(true, false));
        assertFalse(PerfSupport.truthy(false, true));
        assertTrue(PerfSupport.truthy(1, false));
        assertFalse(PerfSupport.truthy(0, true));
        assertTrue(PerfSupport.truthy("TRUE", false));
        assertFalse(PerfSupport.truthy("0", true));
    }

    @Test
    void truthyFallsBackWhenUnreadableOrMissing() {
        assertFalse(PerfSupport.truthy("maybe", false));
        assertTrue(PerfSupport.truthy("maybe", true));
        assertFalse(PerfSupport.truthy(null, false));
        assertTrue(PerfSupport.truthy(null, true));
    }
}
