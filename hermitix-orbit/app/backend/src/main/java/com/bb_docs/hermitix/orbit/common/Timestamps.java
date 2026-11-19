package com.bb_docs.hermitix.orbit.common;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.logging.Logger;

/**
 * 时间与时间戳的小工具——**平台里「字符串时间」的唯一出口**。
 *
 * <p>去 Spring 后没有全局的日期序列化配置，脚本与内核都对「字符串时间」达成一致即可——
 * 默认统一用 `yyyy-MM-dd HH:mm:ss`（与接口文档里的示例一致）。</p>
 *
 * <p><b>可配置（H-14）</b>：时区与日期格式可在「基础配置」里改（键 `locale.timezone` / `locale.dateFormat`），
 * 由 {@code SystemRoutes} 保存时与启动装配时调 {@link #configure} 生效。**格式与时区都要从这里取**，
 * 否则两边用不同 `DateTimeFormatter` 会让「字符串比大小 = 比时间」（保留期清理、登录锁定）失效。</p>
 *
 * <p>时区/格式**只影响此后新生成的时间字符串**：历史数据仍按原样存储（改配置不回溯数据）。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public final class Timestamps {

    private static final Logger LOG = Logger.getLogger(Timestamps.class.getName());

    /** 内置默认：与接口文档示例一致 */
    public static final String DEFAULT_PATTERN = "yyyy-MM-dd HH:mm:ss";

    private static volatile ZoneId zone = ZoneId.systemDefault();
    private static volatile String pattern = DEFAULT_PATTERN;
    private static volatile DateTimeFormatter formatter = DateTimeFormatter.ofPattern(DEFAULT_PATTERN);

    private Timestamps() {
    }

    /**
     * 配置时区与格式（H-14）。任一为空/非法则**保留该项原值**（不因一个坏值把整条时间出口打瘫）。
     *
     * @param zoneId  时区 ID（如 `Asia/Shanghai`、`UTC`）；空或非法则忽略
     * @param newPattern 日期格式（如 `yyyy-MM-dd HH:mm:ss`）；空或非法则忽略
     */
    public static synchronized void configure(String zoneId, String newPattern) {
        if (zoneId != null && !zoneId.trim().isEmpty()) {
            try {
                zone = ZoneId.of(zoneId.trim());
            } catch (RuntimeException error) {
                LOG.warning("时区配置非法，已忽略：" + zoneId);
            }
        }
        if (newPattern != null && !newPattern.trim().isEmpty()) {
            String candidate = newPattern.trim();
            try {
                DateTimeFormatter parsed = DateTimeFormatter.ofPattern(candidate);
                parsed.format(LocalDateTime.now(zone));   // 有些坏格式只在**格式化时**才炸，光 ofPattern 不够
                pattern = candidate;
                formatter = parsed;
            } catch (RuntimeException error) {
                LOG.warning("日期格式配置非法，已忽略：" + newPattern);
            }
        }
    }

    /** 当前时间的字符串形式。 */
    public static String now() {
        return formatter.format(LocalDateTime.now(zone));
    }

    /** 把某个本地时间按当前时区/格式串化（如「锁定到」这种「现在 + N 分钟」）。 */
    public static String format(LocalDateTime time) {
        return formatter.format(time);
    }

    /** 当前时间 + N 分钟（按当前时区），串化；负数为减。 */
    public static String plusMinutes(long minutes) {
        return formatter.format(LocalDateTime.now(zone).plusMinutes(minutes));
    }

    /**
     * 把**从库里读回的时间列**规范成当前格式的时间串，供「字符串比大小」用。
     *
     * <p><b>为什么必须有这一步</b>：同一个时间列在两种库上回来的是**两种 Java 类型**——
     * MySQL 的 {@code datetime(6)} 经 JDBC 回来是 {@link LocalDateTime}（{@code toString()} 是
     * ISO 的 {@code 2026-10-18T15:26:04}，**带 T**）；SQLite 的 {@code text} 回来就是当初写进去的
     * 字符串（{@code 2026-10-18 15:26:04}，**带空格**）。而 {@link #now()} 一律是「带空格」的格式，
     * 于是拿列值直接 {@code compareTo(now())}：'T'（84）> ' '（32）→ **恒判为更大**，
     * 表现成「锁定永远不过期」（实为平台缺陷：MySQL 上用户连错 5 次后**永久**登不进）。
     * SQLite 存 text、原样往返，所以这个坑只在容器（MySQL）形态暴露——冒烟才查得出来。</p>
     *
     * <p>非时间类型（含已经是字符串的）按 {@code toString()} 原样返回，宁少勿错。</p>
     */
    public static String canonical(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof LocalDateTime time) {
            return formatter.format(time);
        }
        if (value instanceof java.sql.Timestamp stamp) {
            return formatter.format(stamp.toLocalDateTime());
        }
        if (value instanceof java.time.OffsetDateTime offset) {
            return formatter.format(offset.atZoneSameInstant(zone).toLocalDateTime());
        }
        if (value instanceof java.time.LocalDate date) {
            return formatter.format(date.atStartOfDay());
        }
        return value.toString();
    }

    /** 生效中的时区 ID。 */
    public static String zoneId() {
        return zone.getId();
    }

    /** 生效中的日期格式。 */
    public static String pattern() {
        return pattern;
    }

    /** 恢复内置默认（时区 = 系统默认、格式 = {@link #DEFAULT_PATTERN}）——供测试复位全局状态。 */
    static void resetToDefaults() {
        zone = ZoneId.systemDefault();
        pattern = DEFAULT_PATTERN;
        formatter = DateTimeFormatter.ofPattern(DEFAULT_PATTERN);
    }
}
