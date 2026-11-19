package com.bb_docs.hermitix.mock.server.tools;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;

/**
 * 日期时间工具（脚本 {@code request.tools.date}）：格式化 / 解析 / 加减 / 时间戳换算。
 *
 * <p>常用格式（银行报文字段）直接给快捷方法（{@code yyyyMMdd} / {@code yyyyMMddHHmmss}），
 * 自定义走 {@code format(pattern)}。用 JDK 的 {@code java.time}（线程安全，与
 * 老 {@code SimpleDateFormat} 不同——脚本在业务池并发执行，后者会串号）。
 */
public final class Dates {

    /** 报文最常用的紧凑格式。 */
    public static final String COMPACT_DATE = "yyyyMMdd";
    public static final String COMPACT_DATETIME = "yyyyMMddHHmmss";
    /** 带毫秒（流水号/日志用）。 */
    public static final String COMPACT_MILLIS = "yyyyMMddHHmmssSSS";

    private final ZoneId zone;

    public Dates() {
        this(ZoneId.systemDefault());
    }

    public Dates(ZoneId zone) {
        this.zone = zone;
    }

    /** 当前时间按给定格式（pattern 为空 → 紧凑日期时间）。 */
    public String now(String pattern) {
        return LocalDateTime.now(zone).format(fmt(pattern));
    }

    /** 当前时间 {@code yyyyMMdd}。 */
    public String today() {
        return LocalDate.now(zone).format(DateTimeFormatter.ofPattern(COMPACT_DATE));
    }

    /** 当前时间 {@code yyyyMMddHHmmss}。 */
    public String timestamp() {
        return LocalDateTime.now(zone).format(DateTimeFormatter.ofPattern(COMPACT_DATETIME));
    }

    /** 当前毫秒时间戳（字符串——避免脚本侧大整数精度问题）。 */
    public String epochMillis() {
        return Long.toString(System.currentTimeMillis());
    }

    /** 日期加减天数（入参与返回同格式）。 */
    public String plusDays(String datetime, String pattern, int days) {
        return parse(datetime, pattern).plusDays(days).format(fmt(pattern));
    }

    /** 日期加减小时。 */
    public String plusHours(String datetime, String pattern, int hours) {
        return parse(datetime, pattern).plusHours(hours).format(fmt(pattern));
    }

    /** 日期加减分钟。 */
    public String plusMinutes(String datetime, String pattern, int minutes) {
        return parse(datetime, pattern).plusMinutes(minutes).format(fmt(pattern));
    }

    /** 日期加减月。 */
    public String plusMonths(String datetime, String pattern, int months) {
        return parse(datetime, pattern).plusMonths(months).format(fmt(pattern));
    }

    /** 两种格式互转。 */
    public String reformat(String datetime, String fromPattern, String toPattern) {
        return parse(datetime, fromPattern).format(fmt(toPattern));
    }

    /** 解析为 {@link LocalDateTime}（非法入参抛异常，不静默返回 null）。 */
    public LocalDateTime parse(String datetime, String pattern) {
        String p = fmt0(pattern);
        String v = datetime == null ? "" : datetime.trim();
        DateTimeFormatter f = DateTimeFormatter.ofPattern(p);
        // 仅日期（无时间部分）时补 00:00:00，使 yyyyMMdd 也能被解析
        if (p.indexOf('H') < 0 && p.indexOf('m') < 0 && p.indexOf('s') < 0) {
            return LocalDate.parse(v, f).atStartOfDay();
        }
        return LocalDateTime.parse(v, f);
    }

    /** 毫秒时间戳 → 指定格式。 */
    public String fromEpochMillis(long millis, String pattern) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone).format(fmt(pattern));
    }

    /** 指定格式 → 毫秒时间戳。 */
    public long toEpochMillis(String datetime, String pattern) {
        return parse(datetime, pattern).atZone(zone).toInstant().toEpochMilli();
    }

    /** 两个日期相差天数（a - b）。 */
    public long daysBetween(String a, String b, String pattern) {
        return java.time.temporal.ChronoUnit.DAYS.between(
            parse(b, pattern).toLocalDate(), parse(a, pattern).toLocalDate());
    }

    /** 兼容旧 {@code java.util.Date}（供上层需要时用）。 */
    public Date toDate(String datetime, String pattern) {
        return Date.from(parse(datetime, pattern).atZone(zone).toInstant());
    }

    private static DateTimeFormatter fmt(String pattern) {
        return DateTimeFormatter.ofPattern(fmt0(pattern));
    }

    private static String fmt0(String pattern) {
        return pattern == null || pattern.isBlank() ? COMPACT_DATETIME : pattern;
    }
}
