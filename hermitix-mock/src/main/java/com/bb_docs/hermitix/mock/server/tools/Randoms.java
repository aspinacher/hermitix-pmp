package com.bb_docs.hermitix.mock.server.tools;

import java.security.SecureRandom;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 随机数据工具（脚本 {@code request.tools.random}）：造测试数据用——
 * 流水号（随机数字串）、卡号（随机数字）、任意字母数字串、区间整数、从集合取样。
 *
 * <p>用 JDK 的 {@link java.security.SecureRandom}（随机性有保证）与
 * {@link ThreadLocalRandom}（高频造数不争锁）。
 * 不引 commons-lang3 的 {@code RandomStringUtils}：其 API 在 3.x 后期已弃用改造，
 * 而本需求（几种字符集 + 长度）用 SecureRandom 十余行即可，且语义完全可控。
 */
public final class Randoms {

    private final SecureRandom secure = new SecureRandom();

    public Randoms() {
    }

    /** UUID（带连字符，36 字符）——幂等键/流水号首选。 */
    public String uuid() {
        return UUID.randomUUID().toString();
    }

    /** UUID 无连字符（32 字符）——对宽度敏感的场景（定长域）。 */
    public String uuid32() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /** 指定长度的随机数字串（首位可为 0）。length&lt;=0 → 空串。 */
    public String digits(int length) {
        if (length <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append((char) ('0' + secure.nextInt(10)));
        }
        return sb.toString();
    }

    /** 指定长度的随机大小写字母+数字串。 */
    public String alnum(int length) {
        return fromCharset("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789", length);
    }

    /** 指定长度的随机小写字母串。 */
    public String letters(int length) {
        return fromCharset("abcdefghijklmnopqrstuvwxyz", length);
    }

    /** 随机十六进制串（length 个字符，小写）。 */
    public String hex(int length) {
        return fromCharset("0123456789abcdef", length);
    }

    /** [min, max] 闭区间随机整数（含两端）；min&gt;max 抛异常。 */
    public int intBetween(int min, int max) {
        if (min > max) {
            throw new IllegalArgumentException("min 不能大于 max: " + min + " > " + max);
        }
        return ThreadLocalRandom.current().nextInt(min, max + 1);
    }

    /** [min, max] 闭区间随机长整数。 */
    public long longBetween(long min, long max) {
        if (min > max) {
            throw new IllegalArgumentException("min 不能大于 max: " + min + " > " + max);
        }
        return ThreadLocalRandom.current().nextLong(min, max + 1);
    }

    /** 从集合里随机取一个；空集合返回 null（调用方自判）。 */
    public String from(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return values.get(ThreadLocalRandom.current().nextInt(values.size()));
    }

    /** 从逗号分隔的字符串里随机取一个（如 {@code "01,02,03"}）。 */
    public String fromCsv(String commaSeparated) {
        if (commaSeparated == null || commaSeparated.isBlank()) {
            return null;
        }
        return from(List.of(commaSeparated.split(",")));
    }

    /** 按给定概率返回 true（0~1）。 */
    public boolean chance(double probability) {
        if (probability <= 0) {
            return false;
        }
        if (probability >= 1) {
            return true;
        }
        return secure.nextDouble() < probability;
    }

    private String fromCharset(String charset, int length) {
        if (length <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(charset.charAt(secure.nextInt(charset.length())));
        }
        return sb.toString();
    }
}
