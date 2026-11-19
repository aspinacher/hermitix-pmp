package com.bb_docs.hermitix.mock.server.job;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/**
 * cron 表达式解析器测试：
 * 字段语法（星号/步进/区间/列表/问号）、nextFireTime 跳跃递进、
 * 周值映射（1=周日）、越界拒绝、不可能表达式防死循环。
 */
class CronExpressionTest {

    private static long at(LocalDateTime t) {
        return t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static LocalDateTime next(String cron, LocalDateTime from) {
        long next = new CronExpression(cron).nextFireTime(at(from));
        return LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(next), ZoneId.systemDefault());
    }

    @Test
    @DisplayName("每 5 秒：0/5 * * * * ?")
    void everyFiveSeconds() {
        var t = next("0/5 * * * * ?", LocalDateTime.of(2026, 9, 17, 10, 0, 0));
        assertEquals(LocalDateTime.of(2026, 9, 17, 10, 0, 5), t);
        t = next("0/5 * * * * ?", LocalDateTime.of(2026, 9, 17, 10, 0, 4));
        assertEquals(LocalDateTime.of(2026, 9, 17, 10, 0, 5), t);
        // 跨分
        t = next("0/5 * * * * ?", LocalDateTime.of(2026, 9, 17, 10, 0, 57));
        assertEquals(LocalDateTime.of(2026, 9, 17, 10, 1, 0), t);
    }

    @Test
    @DisplayName("每日 02:00：0 0 2 * * ?")
    void dailyAtTwo() {
        var t = next("0 0 2 * * ?", LocalDateTime.of(2026, 9, 17, 10, 30, 0));
        assertEquals(LocalDateTime.of(2026, 9, 18, 2, 0, 0), t, "当天已过应取次日");
        t = next("0 0 2 * * ?", LocalDateTime.of(2026, 9, 17, 1, 59, 59));
        assertEquals(LocalDateTime.of(2026, 9, 17, 2, 0, 0), t, "未到点应取当天");
    }

    @Test
    @DisplayName("工作日 9 点（周一~周五）：0 0 9 ? * 2-6")
    void weekdayNine() {
        // 2026-09-17 是周四
        var t = next("0 0 9 ? * 2-6", LocalDateTime.of(2026, 9, 17, 12, 0, 0));
        assertEquals(LocalDateTime.of(2026, 9, 18, 9, 0, 0), t, "周四中午→周五 9 点");
        // 周五中午 → 下周一（跳过周末）
        t = next("0 0 9 ? * 2-6", LocalDateTime.of(2026, 9, 18, 12, 0, 0));
        assertEquals(LocalDateTime.of(2026, 9, 21, 9, 0, 0), t, "2026-09-21 应为周一");
    }

    @Test
    @DisplayName("列表与区间组合：0 10,20 8-18 ? * 1")
    void listAndRange() {
        // 每周日 8~18 点的 10 分与 20 分
        var t = next("0 10,20 8-18 ? * 1", LocalDateTime.of(2026, 9, 17, 10, 0, 0)); // 周四
        // 2026-09-20 周日 8:10
        assertEquals(LocalDateTime.of(2026, 9, 20, 8, 10, 0), t);
    }

    @Test
    @DisplayName("每月 15 日 8 点：0 0 8 15 * ?")
    void monthlyFifteenth() {
        var t = next("0 0 8 15 * ?", LocalDateTime.of(2026, 9, 17, 10, 0, 0));
        assertEquals(LocalDateTime.of(2026, 10, 15, 8, 0, 0), t, "9 月已过 15 日应取 10 月");
    }

    @Test
    @DisplayName("语法错误拒绝：字段数、越界")
    void invalidExpressions() {
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 0 2 * *"), "5 字段应拒绝");
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("60 * * * * ?"), "秒越界");
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("* 60 * * * ?"), "分越界");
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("* * * 0 * ?"), "日越界");
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("* * * * * 8"), "周越界");
    }

    @Test
    @DisplayName("不可能表达式（2 月 30 日）返回 -1 不死循环")
    void impossibleReturnsMinusOne() {
        long next = new CronExpression("0 0 0 30 2 ?").nextFireTime(System.currentTimeMillis());
        assertEquals(-1, next);
    }

    @Test
    @DisplayName("全通配每秒触发")
    void everySecond() {
        var t = next("* * * * * ?", LocalDateTime.of(2026, 9, 17, 10, 0, 30));
        assertEquals(LocalDateTime.of(2026, 9, 17, 10, 0, 31), t);
    }

    @Test
    @DisplayName("非法步进（*/0）⇒ 拒绝")
    void invalidStepRejected() {
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("*/0 * * * * ?"),
            "步进须为正数");
    }

    @Test
    @DisplayName("空字段（仅逗号）⇒ 拒绝")
    void emptyFieldRejected() {
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 0 0 0 0 ,"),
            "字段为空应拒绝");
    }

    // ===== J-2 扩展语义：L / W / # / 年 =====

    @Test
    @DisplayName("日 L：每月最后一天（0 0 2 L * ?）")
    void dayLast() {
        // 2026-09 从 9/17 起 → 9/30（周三）；10 月 → 10/31（周六）
        var t = next("0 0 2 L * ?", LocalDateTime.of(2026, 9, 17, 10, 0, 0));
        assertEquals(LocalDateTime.of(2026, 9, 30, 2, 0, 0), t);
        t = next("0 0 2 L * ?", LocalDateTime.of(2026, 9, 30, 2, 0, 1));
        assertEquals(LocalDateTime.of(2026, 10, 31, 2, 0, 0), t);
    }

    @Test
    @DisplayName("日 LW：每月最后一个工作日（月末为周末则前移）")
    void dayLastWeekday() {
        // 2026-10-31 是周六 → 本月最后一个工作日是 10/30（周五）
        var t = next("0 0 2 LW * ?", LocalDateTime.of(2026, 10, 1, 0, 0, 0));
        assertEquals(LocalDateTime.of(2026, 10, 30, 2, 0, 0), t);
        // 2026-11-30 是周一 → 即月末当天
        t = next("0 0 2 LW * ?", LocalDateTime.of(2026, 10, 31, 0, 0, 0));
        assertEquals(LocalDateTime.of(2026, 11, 30, 2, 0, 0), t);
    }

    @Test
    @DisplayName("日 L-n：月末前 n 天")
    void dayLastMinusN() {
        // 9 月末 30 日，L-3 → 9/27；接着 10 月（31 日）L-3 → 10/28
        var t = next("0 0 2 L-3 * ?", LocalDateTime.of(2026, 9, 17, 10, 0, 0));
        assertEquals(LocalDateTime.of(2026, 9, 27, 2, 0, 0), t);
        t = next("0 0 2 L-3 * ?", LocalDateTime.of(2026, 9, 27, 2, 0, 1));
        assertEquals(LocalDateTime.of(2026, 10, 28, 2, 0, 0), t);
    }

    @Test
    @DisplayName("日 nW：离 n 号最近的工作日（跨月取本月内一侧）")
    void dayNearestWeekday() {
        // 2026-08-15 是周六 → 15W = 8/14（周五）
        var t = next("0 0 2 15W * ?", LocalDateTime.of(2026, 8, 1, 0, 0, 0));
        assertEquals(LocalDateTime.of(2026, 8, 14, 2, 0, 0), t);
        // 2027-01-01 是周五 → 1W = 1/1 当天；从 1/2 起问 → 2 月的 1W
        t = next("0 0 2 1W * ?", LocalDateTime.of(2027, 1, 2, 0, 0, 0));
        assertEquals(LocalDateTime.of(2027, 2, 1, 2, 0, 0), t, "2027-02-01 是周一，1W 即当天");
    }

    @Test
    @DisplayName("周 nL：每月最后一个周 n（7L = 最后一个周六；单独 L 同义）")
    void weekLast() {
        // 2026-09 最后一个周六：9/26；从 9/17 起问 → 9/26
        var t = next("0 0 2 ? * 7L", LocalDateTime.of(2026, 9, 17, 10, 0, 0));
        assertEquals(LocalDateTime.of(2026, 9, 26, 2, 0, 0), t);
        // 单独 L 应同 7L：9/26
        t = next("0 0 2 ? * L", LocalDateTime.of(2026, 9, 17, 10, 0, 0));
        assertEquals(LocalDateTime.of(2026, 9, 26, 2, 0, 0), t);
        // 最后一个周五（6L）：9/25
        t = next("0 0 2 ? * 6L", LocalDateTime.of(2026, 9, 17, 10, 0, 0));
        assertEquals(LocalDateTime.of(2026, 9, 25, 2, 0, 0), t);
    }

    @Test
    @DisplayName("周 n#m：每月第 m 个周 n（6#3 = 第三个周五）")
    void weekNth() {
        // 2026-09 的周五：4/11/18/25 → 第三个是 9/18；从 9/17（周四）起问 → 9/18
        var t = next("0 0 2 ? * 6#3", LocalDateTime.of(2026, 9, 17, 10, 0, 0));
        assertEquals(LocalDateTime.of(2026, 9, 18, 2, 0, 0), t);
        // 从 9/19 起问 → 10 月第三个周五 10/16
        t = next("0 0 2 ? * 6#3", LocalDateTime.of(2026, 9, 19, 0, 0, 0));
        assertEquals(LocalDateTime.of(2026, 10, 16, 2, 0, 0), t);
    }

    @Test
    @DisplayName("年第 7 字段：仅 2027 年触发；2026 不触发跳到 2027")
    void yearField() {
        // 年字段限定 2027；从 2026-09-17 起问 → 2027-01-01 00:00:00
        var t = next("0 0 0 1 1 ? 2027", LocalDateTime.of(2026, 9, 17, 10, 0, 0));
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 0, 0), t);
        // 闰年 2 月 29 日：2028-02-29（周二）
        t = next("0 0 0 29 2 ? 2028", LocalDateTime.of(2026, 9, 17, 10, 0, 0));
        assertEquals(LocalDateTime.of(2028, 2,  29, 0, 0, 0), t);
    }

    @Test
    @DisplayName("特殊语义与普通值组合（1,15,L）：OR 关系")
    void mixedSpecialAndPlain() {
        // 9 月：1、15、月末(30)；从 9/16 起问 → 9/30
        var t = next("0 0 0 1,15,L * ?", LocalDateTime.of(2026, 9, 16, 10, 0, 0));
        assertEquals(LocalDateTime.of(2026, 9, 30, 0, 0, 0), t);
    }

    @Test
    @DisplayName("非法 L/W/# 语法拒绝")
    void invalidSpecialRejected() {
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 0 2 * L *"),
            "L 用在月字段应拒绝");
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 0 2 * * 8L"),
            "nL 的周值越界");
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 0 2 * * 6#6"),
            "n#m 的 m 越界（最大 5）");
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 0 2 32W * ?"),
            "nW 的 n 越界");
        assertThrows(IllegalArgumentException.class, () -> new CronExpression("0 0 0 * * ? 1800"),
            "年越界（1970-2099）");
    }

    @Test
    @DisplayName("扩展语义跨端对照：与 Go/Rust 同一批用例（2026-02，Quartz 1=周日…7=周六）")
    void quartzExtensionsCrossEnd() {
        var from = LocalDateTime.of(2026, 2, 1, 0, 0, 0);
        assertEquals(LocalDateTime.of(2026, 2, 28, 0, 0, 0), next("0 0 0 L * ?", from), "2 月末（平年 28）");
        assertEquals(LocalDateTime.of(2026, 4, 30, 0, 0, 0),
            next("0 0 0 L * ?", LocalDateTime.of(2026, 4, 1, 0, 0, 0)), "4 月末（30）");
        assertEquals(LocalDateTime.of(2026, 2, 27, 0, 0, 0), next("0 0 0 L-1 * ?", from), "月末前 1 天");
        assertEquals(LocalDateTime.of(2026, 2, 25, 0, 0, 0), next("0 0 0 L-3 * ?", from));
        assertEquals(LocalDateTime.of(2026, 2, 27, 0, 0, 0), next("0 0 0 LW * ?", from), "2/28 周六 → 退到 2/27");
        assertEquals(LocalDateTime.of(2026, 2, 16, 0, 0, 0), next("0 0 0 15W * ?", from), "2/15 周日 → 进到 2/16");
        assertEquals(LocalDateTime.of(2026, 2, 27, 0, 0, 0), next("0 0 0 ? * 6L", from), "最后一个周五（6=周五）");
        assertEquals(LocalDateTime.of(2026, 2, 28, 0, 0, 0), next("0 0 0 ? * 7L", from), "最后一个周六（7=周六）");
        assertEquals(LocalDateTime.of(2026, 2, 26, 0, 0, 0), next("0 0 0 ? * 5L", from), "最后一个周四");
        assertEquals(LocalDateTime.of(2026, 2, 6, 0, 0, 0), next("0 0 0 ? * 6#1", from), "第 1 个周五");
        assertEquals(LocalDateTime.of(2026, 2, 7, 0, 0, 0), next("0 0 0 ? * 7#1", from), "第 1 个周六");
        assertEquals(LocalDateTime.of(2026, 2, 9, 0, 0, 0), next("0 0 0 ? * 2#2", from), "第 2 个周一");
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 0, 0), next("0 0 0 1 1 ? 2027", from), "年过滤");
    }
}