package com.bb_docs.hermitix.mock.server.job;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * 紧凑 cron 表达式解析器（Quartz 子集，6 或 7 字段：秒 分 时 日 月 周 [年]）。
 *
 * <p>每字段支持：星号、问号（仅日/周，等同星号）、{@code a/n} 步进、{@code a-b} 区间、
 * {@code a,b,c} 列表、组合 {@code a-b/n}。周字段：1=周日 ... 7=周六（Quartz 习惯）。
 *
 * <p>扩展语义（J-2）：
 * <ul>
 *   <li>日字段：{@code L}（月末）/ {@code LW}（本月最后一个工作日）/ {@code L-n}（月末前 n 天）/
 *       {@code nW}（离 n 号最近的工作日；调整跨月时取本月另一侧）</li>
 *   <li>周字段：{@code nL}（每月最后一个周 n）/ {@code n#m}（每月第 m 个周 n）；
 *       单独 {@code L} = 7L（每月最后一个周六）</li>
 *   <li>第 7 字段：年（1970-2099，支持区间/列表/步进；缺省或 {@code *} 不限）</li>
 * </ul>
 * 特殊语义与同字段的普通值是 OR 关系（如 {@code 1,15,L}）；日与周字段之间仍为 AND（其一应为 ?）。
 *
 * <p>nextFireTime：按字段跳跃递进——未命中的最小粒度字段进位并把更小字段清零，
 * 上限 5000 次迭代防不可能表达式（如 2 月 30 日）死循环。
 */
public class CronExpression {

    private static final String[] NAMES = {"秒", "分", "时", "日", "月", "周"};
    private static final int[] MIN = {0, 0, 0, 1, 1, 1};
    private static final int[] MAX = {59, 59, 23, 31, 12, 7};
    private static final int YEAR_MIN = 1970;
    private static final int YEAR_MAX = 2099;

    /** 按具体日期求值的特殊语义（L/W/# 依赖当月日历，固定值集合表达不了）。 */
    @FunctionalInterface
    private interface DateMatcher {
        boolean matches(LocalDateTime t);
    }

    /** 六个字段的允许值集合（秒/分/时/日/月/周；日/周全为特殊语义时值集合为空、只走匹配器）。 */
    private final List<TreeSet<Integer>> fields = new ArrayList<>();
    /** 日字段特殊语义（L/LW/L-n/nW），与日值集合 OR。 */
    private final List<DateMatcher> dayMatchers = new ArrayList<>();
    /** 周字段特殊语义（nL/n#m），与周值集合 OR。 */
    private final List<DateMatcher> weekMatchers = new ArrayList<>();
    /** 年字段值集合（未指定第 7 字段或为 * 时为 null=不限）。 */
    private final TreeSet<Integer> yearValues;
    private final String expression;

    public CronExpression(String expression) {
        this.expression = expression;
        String[] parts = expression.trim().split("\\s+");
        if (parts.length != 6 && parts.length != 7) {
            throw new IllegalArgumentException(
                "cron 须为 6 或 7 字段（秒 分 时 日 月 周 [年]）: " + expression);
        }
        for (int i = 0; i < 6; i++) {
            List<DateMatcher> matchers = i == 3 ? dayMatchers : i == 5 ? weekMatchers : null;
            TreeSet<Integer> values = parseField(parts[i], i, matchers);
            if (values.isEmpty() && (matchers == null || matchers.isEmpty())) {
                throw new IllegalArgumentException("字段为空: " + parts[i]);
            }
            fields.add(values);
        }
        this.yearValues = parts.length == 7 ? parseYear(parts[6]) : null;
    }

    private static TreeSet<Integer> parseField(String text, int idx, List<DateMatcher> matchers) {
        TreeSet<Integer> values = new TreeSet<>();
        for (String token : text.split(",")) {
            String t = token.trim();
            if (t.isEmpty()) {
                continue;
            }
            if (t.indexOf('L') >= 0 || t.indexOf('W') >= 0 || t.indexOf('#') >= 0) {
                if (idx != 3 && idx != 5) {
                    throw new IllegalArgumentException(NAMES[idx] + " 字段不支持 L/W/# 语义: " + token);
                }
                matchers.add(idx == 3 ? parseDaySpecial(t) : parseWeekSpecial(t));
                continue;
            }
            int step = 1;
            String range = t;
            int slash = t.indexOf('/');
            if (slash >= 0) {
                range = t.substring(0, slash);
                step = Integer.parseInt(t.substring(slash + 1));
                if (step <= 0) {
                    throw new IllegalArgumentException("步进须为正数: " + token);
                }
            }
            int from = MIN[idx], to = MAX[idx];
            if ("*".equals(range) || "?".equals(range)) {
                // 全区间
            } else if (range.contains("-")) {
                String[] ab = range.split("-", 2);
                from = Integer.parseInt(ab[0]);
                to = Integer.parseInt(ab[1]);
            } else {
                from = Integer.parseInt(range);
                to = slash >= 0 ? MAX[idx] : from; // a/n = 从 a 到字段最大值步进 n（Quartz 语义）
            }
            if (from < MIN[idx] || to > MAX[idx] || from > to) {
                throw new IllegalArgumentException(
                    "字段越界: " + token + "（" + NAMES[idx] + " 范围 " + MIN[idx] + "-" + MAX[idx] + "）");
            }
            for (int v = from; v <= to; v += step) {
                values.add(v);
            }
        }
        return values;
    }

    /** 日字段特殊语义：L / LW / L-n / nW。 */
    private static DateMatcher parseDaySpecial(String token) {
        if (token.equals("L")) {
            return t -> t.getDayOfMonth() == t.toLocalDate().lengthOfMonth();
        }
        if (token.equals("LW")) {
            // 本月最后一个工作日：从月末向前退到首个工作日（最多退 2 天）
            return t -> {
                LocalDate end = t.toLocalDate().withDayOfMonth(t.toLocalDate().lengthOfMonth());
                while (!isWeekday(end)) {
                    end = end.minusDays(1);
                }
                return t.getDayOfMonth() == end.getDayOfMonth();
            };
        }
        if (token.startsWith("L-")) {
            int n = Integer.parseInt(token.substring(2));
            if (n < 0 || n > 30) {
                throw new IllegalArgumentException("L-n 的 n 须为 0-30: " + token);
            }
            return t -> t.getDayOfMonth() == t.toLocalDate().lengthOfMonth() - n;
        }
        if (token.endsWith("W")) {
            int n = Integer.parseInt(token.substring(0, token.length() - 1));
            if (n < 1 || n > 31) {
                throw new IllegalArgumentException("nW 的 n 须为 1-31: " + token);
            }
            return t -> {
                LocalDate d = t.toLocalDate();
                if (n > d.lengthOfMonth()) {
                    return false;   // 当月没有这一天（如 2 月的 31W）→ 本月不触发
                }
                return t.getDayOfMonth() == nearestWeekday(d.withDayOfMonth(n)).getDayOfMonth();
            };
        }
        throw new IllegalArgumentException("无法识别的日字段语义: " + token);
    }

    /** 离 base（本月内某天）最近的工作日：周六 → 前一天，周日 → 后一天；
     *  调整后跨出本月则取本月另一侧（1 号周六 → 3 号周一，31 号周日 → 29 号周五）。 */
    private static LocalDate nearestWeekday(LocalDate base) {
        LocalDate target = base;
        if (base.getDayOfWeek() == java.time.DayOfWeek.SATURDAY) {
            target = base.minusDays(1);
        } else if (base.getDayOfWeek() == java.time.DayOfWeek.SUNDAY) {
            target = base.plusDays(1);
        }
        if (target.getMonth() != base.getMonth()) {
            target = base.getDayOfWeek() == java.time.DayOfWeek.SATURDAY
                ? base.plusDays(2) : base.minusDays(2);
        }
        return target;
    }

    /** 周字段特殊语义：nL / n#m / L（=7L）。 */
    private static DateMatcher parseWeekSpecial(String token) {
        if (token.equals("L")) {
            return lastOfWeek(7);   // Quartz：周字段单独 L = 每月最后一个周六
        }
        if (token.endsWith("L")) {
            int n = Integer.parseInt(token.substring(0, token.length() - 1));
            if (n < 1 || n > 7) {
                throw new IllegalArgumentException("nL 的周值须为 1-7: " + token);
            }
            return lastOfWeek(n);
        }
        if (token.indexOf('#') >= 0) {
            String[] ab = token.split("#", 2);
            int n = Integer.parseInt(ab[0]);
            int m = Integer.parseInt(ab[1]);
            if (n < 1 || n > 7 || m < 1 || m > 5) {
                throw new IllegalArgumentException("n#m 须为 周值1-7 # 序号1-5: " + token);
            }
            return t -> cronDayOfWeek(t) == n && (t.getDayOfMonth() - 1) / 7 + 1 == m;
        }
        throw new IllegalArgumentException("无法识别的周字段语义: " + token);
    }

    /** 每月最后一个周 n：本日是周 n，且再过 7 天就出本月。 */
    private static DateMatcher lastOfWeek(int n) {
        return t -> cronDayOfWeek(t) == n
            && t.getDayOfMonth() + 7 > t.toLocalDate().lengthOfMonth();
    }

    private static boolean isWeekday(LocalDate d) {
        return d.getDayOfWeek().getValue() <= 5;
    }

    /** cron 周值：周日=1 ... 周六=7（ISO 周一=1..周日=7 转换）。 */
    private static int cronDayOfWeek(LocalDateTime t) {
        return t.getDayOfWeek().getValue() % 7 + 1;
    }

    private static TreeSet<Integer> parseYear(String text) {
        if ("*".equals(text.trim()) || "?".equals(text.trim())) {
            return null;
        }
        TreeSet<Integer> values = new TreeSet<>();
        for (String token : text.split(",")) {
            String t = token.trim();
            if (t.isEmpty()) {
                continue;
            }
            int step = 1;
            String range = t;
            int slash = t.indexOf('/');
            if (slash >= 0) {
                range = t.substring(0, slash);
                step = Integer.parseInt(t.substring(slash + 1));
                if (step <= 0) {
                    throw new IllegalArgumentException("步进须为正数: " + token);
                }
            }
            int from, to;
            if (range.contains("-")) {
                String[] ab = range.split("-", 2);
                from = Integer.parseInt(ab[0]);
                to = Integer.parseInt(ab[1]);
            } else {
                from = Integer.parseInt(range);
                to = slash >= 0 ? YEAR_MAX : from;
            }
            if (from < YEAR_MIN || to > YEAR_MAX || from > to) {
                throw new IllegalArgumentException(
                    "字段越界: " + token + "（年 范围 " + YEAR_MIN + "-" + YEAR_MAX + "）");
            }
            for (int v = from; v <= to; v += step) {
                values.add(v);
            }
        }
        if (values.isEmpty()) {
            throw new IllegalArgumentException("字段为空: " + text);
        }
        return values;
    }

    /**
     * 计算自 fromMillis（不含）之后的下一次触发时间；超过 5000 次迭代未命中返回 -1。
     */
    public long nextFireTime(long fromMillis) {
        LocalDateTime time = LocalDateTime.ofInstant(
            Instant.ofEpochMilli(fromMillis), ZoneId.systemDefault())
            .plusSeconds(1)
            .withNano(0);
        long deadlineIterations = 5000;
        for (int iter = 0; iter < deadlineIterations; iter++) {
            // 年（第 7 字段未指定时不限）
            if (yearValues != null && !yearValues.contains(time.getYear())) {
                time = advanceYear(time);
                continue;
            }
            // 月
            if (!fields.get(4).contains(time.getMonthValue())) {
                time = advanceMonth(time);
                continue;
            }
            // 日（普通值 OR 特殊语义 L/LW/L-n/nW）
            if (!matchesDay(time)) {
                time = advanceDay(time);
                continue;
            }
            // 周（普通值 OR 特殊语义 nL/n#m）
            if (!matchesWeek(time)) {
                time = advanceDay(time);
                continue;
            }
            // 时
            if (!fields.get(2).contains(time.getHour())) {
                time = advanceHour(time);
                continue;
            }
            // 分
            if (!fields.get(1).contains(time.getMinute())) {
                time = advanceMinute(time);
                continue;
            }
            // 秒
            if (!fields.get(0).contains(time.getSecond())) {
                Integer next = fields.get(0).higher(time.getSecond());
                if (next != null) {
                    time = time.withSecond(next);
                } else {
                    time = advanceMinute(time);
                }
                continue;
            }
            return time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        }
        return -1;
    }

    private boolean matchesDay(LocalDateTime t) {
        if (fields.get(3).contains(t.getDayOfMonth())) {
            return true;
        }
        for (DateMatcher m : dayMatchers) {
            if (m.matches(t)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesWeek(LocalDateTime t) {
        if (fields.get(5).contains(cronDayOfWeek(t))) {
            return true;
        }
        for (DateMatcher m : weekMatchers) {
            if (m.matches(t)) {
                return true;
            }
        }
        return false;
    }

    private static LocalDateTime advanceMinute(LocalDateTime t) {
        return t.plusMinutes(1).withSecond(0);
    }

    private static LocalDateTime advanceHour(LocalDateTime t) {
        return t.plusHours(1).withMinute(0).withSecond(0);
    }

    private static LocalDateTime advanceDay(LocalDateTime t) {
        return t.plusDays(1).withHour(0).withMinute(0).withSecond(0);
    }

    private static LocalDateTime advanceMonth(LocalDateTime t) {
        return t.plusMonths(1).withDayOfMonth(1).withHour(0).withMinute(0).withSecond(0);
    }

    private static LocalDateTime advanceYear(LocalDateTime t) {
        return t.plusYears(1).withDayOfYear(1).withHour(0).withMinute(0).withSecond(0);
    }

    @Override
    public String toString() {
        return expression;
    }
}
