package com.bb_docs.hermitix.mock.server.job;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CronExpression 的错误路径补测（2026-11-17，solo 实测 20 行未覆盖）：
 * 空字段与空 token / L-n 越界 / nW 短月不触发 / 无法识别的日与周语义 /
 * nearestWeekday 跨月回退（月初周六→周一）/ 年字段 step、range、空 token、空字段 /
 * toString。
 */
class CronExpressionErrorTest {

    private static long millis(int y, int m, int d) {
        return LocalDateTime.of(y, m, d, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static LocalDateTime at(long epochMillis) {
        return LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault());
    }

    @Test
    @DisplayName("拆分后字段为空（逗号孤悬）→ 明确报错")
    void emptyFieldAfterSplit() {
        var e = assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 , 0 * * ?"));
        assertTrue(e.getMessage().contains("字段为空"), e.getMessage());
    }

    @Test
    @DisplayName("多 token 里的空 token 跳过（0,,5 → {0,5}）")
    void emptyTokenSkipped() {
        assertDoesNotThrow(() -> new CronExpression("0 0,,5 0 * * ?"),
            "空 token 应跳过而非报错");
    }

    @Test
    @DisplayName("L-n 的 n 超界（L-31）→ 明确报错")
    void lMinusNOutOfRange() {
        var e = assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 0 0 L-31 * ?"));
        assertTrue(e.getMessage().contains("L-n"), e.getMessage());
    }

    @Test
    @DisplayName("nW 短月不触发（31W 遇 2 月）→ 跳到 3 月的最近工作日")
    void nwSkipsShortMonth() {
        var cron = new CronExpression("0 0 0 31W * ?");
        long next = cron.nextFireTime(millis(2026, 2, 1));
        var t = at(next);
        assertEquals(3, t.getMonthValue(), "2 月无 31 日,应跳到 3 月");
        assertEquals(31, t.getDayOfMonth(), "3 月 31 日是周二,31W 即当日");
    }

    @Test
    @DisplayName("无法识别的日字段语义（LL）→ 明确报错")
    void unrecognizedDaySemantic() {
        var e = assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 0 0 LL * ?"));
        assertTrue(e.getMessage().contains("无法识别的日字段语义"), e.getMessage());
    }

    @Test
    @DisplayName("nearestWeekday 跨月回退：月初周六（2026-08-01）→ 周一 8/3")
    void nearestWeekdayCrossMonthRollsForward() {
        var cron = new CronExpression("0 0 0 1W * ?");
        long next = cron.nextFireTime(millis(2026, 7, 15));
        var t = at(next);
        assertEquals(2026, t.getYear());
        assertEquals(8, t.getMonthValue(), "应落在 8 月");
        assertEquals(3, t.getDayOfMonth(), "8/1 是周六:跨月回退(7/31)后须滚回 8/3(周一)");
    }

    @Test
    @DisplayName("无法识别的周字段语义（LW）→ 明确报错")
    void unrecognizedWeekSemantic() {
        var e = assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 0 0 ? * LW"));
        assertTrue(e.getMessage().contains("无法识别的周字段语义"), e.getMessage());
    }

    @Test
    @DisplayName("年字段空 token 跳过（2026,,2027）")
    void yearEmptyTokenSkipped() {
        assertDoesNotThrow(() -> new CronExpression("0 0 0 * * ? 2026,,2027"));
    }

    @Test
    @DisplayName("年字段 step（2026/2）合法；step 非正（2026/0）明确报错")
    void yearStepChecks() {
        assertDoesNotThrow(() -> new CronExpression("0 0 0 * * ? 2026/2"), "正步进应接受");
        var e = assertThrows(IllegalArgumentException.class,
            () -> new CronExpression("0 0 0 * * ? 2026/0"));
        assertTrue(e.getMessage().contains("步进须为正数"), e.getMessage());
    }

    @Test
    @DisplayName("年字段区间（2026-2030）合法")
    void yearRangeAccepted() {
        assertDoesNotThrow(() -> new CronExpression("0 0 0 * * ? 2026-2030"));
    }

    @Test
    @DisplayName("年字段全空（,,）→ 明确报错")
    void yearFieldEmptyThrows() {
        var e = assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 0 0 * * ? ,,"));
        assertTrue(e.getMessage().contains("字段为空"), e.getMessage());
    }

    @Test
    @DisplayName("年字段 * / ?：不限年（yearValues 归 null）")
    void yearStarMeansUnbounded() {
        assertDoesNotThrow(() -> new CronExpression("0 0 0 * * ? *"));
        assertDoesNotThrow(() -> new CronExpression("0 0 0 * * ? ?"));
    }

    @Test
    @DisplayName("toString 返回原表达式")
    void toStringReturnsExpression() {
        String expr = "0 0 2 * * ?";
        assertEquals(expr, new CronExpression(expr).toString());
    }
}