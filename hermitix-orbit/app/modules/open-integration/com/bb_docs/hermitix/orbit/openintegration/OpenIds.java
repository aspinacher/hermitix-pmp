package com.bb_docs.hermitix.orbit.openintegration;

import java.math.BigInteger;
import java.security.SecureRandom;

/**
 * ULID 主键生成（26 位 Crockford Base32：48 位毫秒时间戳 + 80 位随机数）。
 *
 * <p><b>为什么用 ULID 而不是自增整数</b>：横切表族与数据规约 §3.1 定了「新表用 ULID
 * （char(26)），存量 bigint 不改键」。ULID 有两个本模块用得上的性质：
 * ① <b>时间有序</b>——按 id 排序即按创建时间排序，列表页不需要额外的排序键；
 * ② <b>应用侧生成</b>——不依赖数据库自增，因而可以先算出 id 再插入（见 OpenSupport 的说明）。</p>
 *
 * <p><b>同毫秒内单调递增</b>：同一毫秒里的多个 id 用随机段 +1 递增，而不是重新取随机数——
 * 否则同一毫秒内的 id 顺序是随机的，「按 id 排序即按时间排序」这句话只在毫秒粒度上成立，
 * 列表页翻页时会看到行偶尔跳动。这里让随机段单调递增，代价只是同毫秒内 id 不再完全随机。</p>
 *
 * <p>字母表用 Crockford Base32（去掉 I / L / O / U，避免与 1 / 0 混淆），大小写不敏感；
 * 首字符只可能取 0–7（128 位放进 26×5 位时高位补零），这正是 ULID 规范的样子。</p>
 *
 * @author aspinacher
 * @since 2026-11-28
 */
final class OpenIds {

    /** Crockford Base32 字母表（无 I / L / O / U）。 */
    private static final char[] ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();

    /** 随机段占 80 位。 */
    private static final int RANDOM_BITS = 80;

    private static final SecureRandom RANDOM = new SecureRandom();

    /** 同一毫秒内的随机段递增用。 */
    private static BigInteger lastRandom = BigInteger.ZERO;

    /** 上一枚 id 的毫秒时间戳。 */
    private static long lastMillis = -1L;

    private OpenIds() {
    }

    /**
     * 下一枚 ULID。
     *
     * @return 26 位大写 Crockford Base32 字符串
     */
    static synchronized String next() {
        long now = System.currentTimeMillis();
        BigInteger randomness;
        if (now <= lastMillis) {
            // 同一毫秒（或时钟回拨）：随机段 +1，保证单调不倒退
            now = lastMillis;
            randomness = lastRandom.add(BigInteger.ONE).mod(BigInteger.ONE.shiftLeft(RANDOM_BITS));
        } else {
            randomness = new BigInteger(RANDOM_BITS, RANDOM);
            lastMillis = now;
        }
        lastRandom = randomness;
        return encode(now, randomness);
    }

    /**
     * 把「毫秒时间戳 + 随机段」编码成 26 位 ULID。
     *
     * @param millis    毫秒时间戳（48 位）
     * @param randomness 随机段（80 位）
     * @return 26 位 ULID
     */
    private static String encode(long millis, BigInteger randomness) {
        BigInteger value = BigInteger.valueOf(millis).shiftLeft(RANDOM_BITS).or(randomness);
        char[] out = new char[26];
        // 从最低 5 位开始填，最高位补出的两个 0 让首字符落在 0–7
        for (int i = 25; i >= 0; i--) {
            out[i] = ALPHABET[value.and(BigInteger.valueOf(31)).intValue()];
            value = value.shiftRight(5);
        }
        return new String(out);
    }
}
