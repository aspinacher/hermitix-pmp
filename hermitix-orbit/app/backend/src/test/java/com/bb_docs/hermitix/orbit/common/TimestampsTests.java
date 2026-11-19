package com.bb_docs.hermitix.orbit.common;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全局时间出口的可配置性（H-14）：时区 / 格式改得动、坏值不把出口打瘫、且**处处同口径**。
 *
 * <p>关键不变量：{@link Timestamps#plusMinutes} 与 {@link Timestamps#now()} 必须同时区/同格式——
 * 保留期清理、登录锁定的「字符串比大小 = 比时间」全靠这一点，两边用不同 formatter 就会错。</p>
 *
 * @author aspinacher
 * @since 2026-10-12
 */
class TimestampsTests {

    @AfterEach
    void restoreDefaults() {
        Timestamps.resetToDefaults();   // 全局单例，测完必须复位，别影响别的用例
    }

    @Test
    void defaultsAreStable() {
        Timestamps.resetToDefaults();
        assertEquals(Timestamps.DEFAULT_PATTERN, Timestamps.pattern());
        assertEquals(19, Timestamps.now().length(), "默认 yyyy-MM-dd HH:mm:ss 长度 19");
    }

    @Test
    void configureAppliesZoneAndPattern() {
        Timestamps.configure("UTC", "yyyy/MM/dd");
        assertEquals("UTC", Timestamps.zoneId());
        assertEquals("yyyy/MM/dd", Timestamps.pattern());
        String now = Timestamps.now();
        assertEquals(10, now.length());
        assertEquals('/', now.charAt(4));
        assertEquals('/', now.charAt(7));
    }

    @Test
    void invalidValuesAreIgnoredNotFatal() {
        Timestamps.configure("UTC", "yyyy/MM/dd");
        // 坏时区 / 坏格式（未配对引号）：忽略该项、不抛异常、不改变已有配置
        Timestamps.configure("Not/AZone", "yyyy MM '");
        assertEquals("UTC", Timestamps.zoneId());
        assertEquals("yyyy/MM/dd", Timestamps.pattern());
        // 空值同样忽略
        Timestamps.configure("", "  ");
        assertEquals("yyyy/MM/dd", Timestamps.pattern());
    }

    @Test
    void plusMinutesSharesPatternWithNow() {
        Timestamps.configure("UTC", "yyyy/MM/dd HH:mm");
        String future = Timestamps.plusMinutes(15);
        String past = Timestamps.plusMinutes(-15);
        assertEquals(16, future.length());
        assertTrue(future.matches("\\d{4}/\\d{2}/\\d{2} \\d{2}:\\d{2}"));
        assertFalse(future.equals(past));
        // 与 now() 同格式（同长度、同分隔符）——这是字符串比大小能成立的前提
        assertEquals(Timestamps.now().length(), future.length());
    }

    @Test
    void formatUsesCurrentPattern() {
        Timestamps.configure("UTC", "yyyyMMdd");
        assertEquals("20260101", Timestamps.format(LocalDateTime.of(2026, 1, 1, 8, 30)));
        Timestamps.configure("UTC", "yyyy-MM-dd HH:mm:ss");
        assertEquals("2026-01-01 08:30:00", Timestamps.format(LocalDateTime.of(2026, 1, 1, 8, 30)));
    }

    @Test
    void canonicalNormalizesTemporalTypesToPattern() {
        Timestamps.configure("UTC", "yyyy-MM-dd HH:mm:ss");
        // MySQL：datetime(6) 经 JDBC 回来是 LocalDateTime，toString 带 'T'
        assertEquals("2026-10-18 15:26:04",
            Timestamps.canonical(LocalDateTime.of(2026, 10, 18, 15, 26, 4)));
        // SQLite：text 列回来就是当初写进去的字符串——原样返回
        assertEquals("2026-10-18 15:26:04", Timestamps.canonical("2026-10-18 15:26:04"));
        // JDBC Timestamp 形态也要认
        assertEquals("2026-10-18 15:26:04",
            Timestamps.canonical(java.sql.Timestamp.valueOf("2026-10-18 15:26:04")));
        assertEquals("", Timestamps.canonical(null));
    }

    @Test
    void canonicalMakesLockComparisonCorrect() {
        // 回归：MySQL 上「锁定已过期」必须判为**未锁定**。修复前 LocalDateTime 直接 toString
        // 带 'T'，'T'(84) > ' '(32) 使 compareTo 恒为正 → 锁定永不过期（平台缺陷）。
        Timestamps.configure("UTC", "yyyy-MM-dd HH:mm:ss");
        String lockedUntil = Timestamps.canonical(LocalDateTime.of(2026, 10, 18, 15, 26, 4));
        String now = "2026-10-18 18:52:04";   // 比锁定时刻晚约 3.5 小时
        assertTrue(lockedUntil.compareTo(now) <= 0, "已过期的锁定不该再算锁着");
        // 反过来：锁定时刻在未来 → 仍算锁着
        String future = Timestamps.canonical(LocalDateTime.of(2026, 10, 18, 19, 0, 0));
        assertTrue(future.compareTo(now) > 0);
    }
}
