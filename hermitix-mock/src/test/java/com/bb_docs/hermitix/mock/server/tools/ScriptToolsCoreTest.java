package com.bb_docs.hermitix.mock.server.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 脚本工具库基础能力测试（《平台公共/13》T1/T3/T5）：编解码、摘要、随机、日期、
 * 金额、脱敏、字符串、报文转换、缓存。
 *
 * <p>断言口径：能取**标准向量**的用标准向量（base64/md5/sha1/sha256/sm3），
 * 领域规则（金额大写/脱敏/定长）用**具体期望值**——避免"只测不炸"的空断言。
 */
class ScriptToolsCoreTest {

    private final Codecs encode = new Codecs();
    private final Digests digest = new Digests();
    private final Randoms random = new Randoms();
    private final Dates date = new Dates();
    private final Amounts amount = new Amounts();
    private final Masks mask = new Masks();
    private final Strs str = new Strs();
    private final Payloads payload = new Payloads();

    // ===== 编解码（标准向量） =====

    @Test
    @DisplayName("base64/hex/url：标准向量与 round-trip")
    void codecs() {
        assertEquals("aGVsbG8=", encode.base64("hello"));
        assertEquals("hello", encode.base64Decode("aGVsbG8="));
        assertEquals(5, encode.base64DecodeBytes("aGVsbG8=").length);
        assertEquals("aGVsbG8", encode.base64Url("hello"));
        assertEquals("68656c6c6f", encode.hexText("hello"));
        assertEquals("hello", new String(encode.unhex("68656c6c6f"), java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("a+b%2Bc", encode.urlEncode("a b+c"), "URLEncoder 为表单口径：空格→+");
        assertEquals("a b+c", encode.urlDecode("a%20b%2Bc"));
        // 中文 round-trip（UTF-8 边界）
        assertEquals("你好，世界", encode.base64Decode(encode.base64("你好，世界")));
        assertEquals("你好", new String(encode.unhex(encode.hexText("你好")), java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("base64 容忍换行折行；非法 hex 长度抛异常")
    void codecEdgeCases() {
        assertEquals("hello", encode.base64Decode("aGVs\nbG8=\n"));
        assertThrows(IllegalArgumentException.class, () -> encode.unhex("abc"));
        assertThrows(IllegalArgumentException.class, () -> encode.unhex("zz"));
        assertThrows(IllegalArgumentException.class, () -> encode.base64Decode("!!!not-base64!!!"));
    }

    // ===== 摘要（标准向量） =====

    @Test
    @DisplayName("摘要：MD5/SHA-1/SHA-256 标准向量（abc）")
    void digests() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", digest.md5("abc"));
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", digest.sha1("abc"));
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", digest.sha256("abc"));
        // 空串是合法输入（不是 null 语义）
        assertNotEquals(null, digest.md5(""));
        assertEquals("0", digest.crc32(""));
        // HMAC 与 key 有关（同文不同 key 必不同）
        assertNotEquals(digest.hmacSha256("k1", "abc"), digest.hmacSha256("k2", "abc"));
    }

    // ===== 随机 =====

    @Test
    @DisplayName("随机：长度/字符集/区间；区间非法抛异常")
    void randoms() {
        assertEquals(20, random.digits(20).length());
        assertTrue(random.digits(100).matches("[0-9]{100}"));
        assertEquals(8, random.alnum(8).length());
        assertTrue(random.letters(6).matches("[a-z]{6}"));
        assertEquals(36, random.uuid().length());
        assertEquals(32, random.uuid32().length());
        assertTrue(random.hex(10).matches("[0-9a-f]{10}"));
        for (int i = 0; i < 50; i++) {
            int v = random.intBetween(5, 7);
            assertTrue(v >= 5 && v <= 7, "区间越界: " + v);
        }
        assertThrows(IllegalArgumentException.class, () -> random.intBetween(9, 1));
        assertNull(random.from(java.util.List.of()));
        assertEquals("01", random.fromCsv("01"));
    }

    // ===== 日期 =====

    @Test
    @DisplayName("日期：格式化/解析/加减/换算（yyyyMMdd 与 yyyyMMddHHmmss）")
    void dates() {
        assertTrue(date.today().matches("[0-9]{8}"));
        assertTrue(date.timestamp().matches("[0-9]{14}"));
        assertEquals("20260131", date.plusDays("20260130", "yyyyMMdd", 1));
        assertEquals("20260129", date.plusDays("20260130", "yyyyMMdd", -1));
        assertEquals("20260228", date.plusDays("20260131", "yyyyMMdd", 28));
        assertEquals("20260301", date.plusMonths("20260101", "yyyyMMdd", 2));
        assertEquals("20260101000000", date.reformat("20260101", "yyyyMMdd", "yyyyMMddHHmmss"));
        assertTrue(date.now("").matches("[0-9]{14}"), "空格式应退化为紧凑日期时间");
        long ms = date.toEpochMillis("20260101", "yyyyMMdd");
        assertEquals("20260101", date.fromEpochMillis(ms, "yyyyMMdd"));
        assertEquals(1, date.daysBetween("20260102", "20260101", "yyyyMMdd"));
        assertThrows(Exception.class, () -> date.parse("2026-13-45", "yyyyMMdd"));
    }

    // ===== 金额（领域规则） =====

    @Test
    @DisplayName("金额：元↔分（无浮点误差）、大写规则、定长补零")
    void amounts() {
        assertEquals(123456L, amount.toFen("1234.56"));
        assertEquals("1234.56", amount.toYuan(123456L));
        assertEquals("001234.56", amount.toYuanFixed(123456L, 9));
        assertEquals("000000123456", amount.toFenFixed(123456L, 12));
        // 浮点陷阱：0.1+0.2 在 double 下是 0.30000000000000004
        assertEquals(30L, amount.toFen(amount.add("0.1", "0.2")));

        assertEquals("零元整", amount.toChinese("0"));
        assertEquals("壹元整", amount.toChinese("1"));
        assertEquals("壹拾元整", amount.toChinese("10"));
        assertEquals("壹佰元整", amount.toChinese("100"));
        assertEquals("壹仟元整", amount.toChinese("1000"));
        assertEquals("壹万元整", amount.toChinese("10000"));
        assertEquals("壹拾万元整", amount.toChinese("100000"));
        assertEquals("壹佰万元整", amount.toChinese("1000000"));
        assertEquals("壹亿元整", amount.toChinese("100000000"));
        assertEquals("壹万零壹元整", amount.toChinese("10001"));
        assertEquals("壹亿零壹元整", amount.toChinese("100000001"));
        assertEquals("壹仟贰佰叁拾肆元伍角陆分", amount.toChinese("1234.56"));
        assertEquals("壹元零伍分", amount.toChinese("1.05"));
        assertEquals("伍角", amount.toChinese("0.5"));
        assertEquals("伍分", amount.toChinese("0.05"));
        assertEquals("壹佰贰拾叁亿肆仟伍佰陆拾柒万捌仟玖佰零壹元整", amount.toChinese("12345678901"));
        assertEquals("负壹元整", amount.toChinese("-1"));
        assertTrue(amount.compare("2.00", "1.99") > 0);
    }

    // ===== 脱敏 =====

    @Test
    @DisplayName("脱敏：卡号/手机/身份证/姓名/邮箱；过短入参保守处理")
    void masks() {
        assertEquals("622202*********0123", mask.card("6222021234567890123"));
        assertEquals("138****1234", mask.phone("13812341234"));
        assertEquals("110101********1234", mask.idCard("110101199001011234"));
        assertEquals("张**", mask.name("张三丰"));
        assertEquals("张", mask.name("张"));
        assertEquals("a***@example.com", mask.email("abcd@example.com"));
        // 过短（≤4 位）：保守全掩码（保留任何一段都可能暴露全串）
        assertEquals("****", mask.card("1234"));
        assertEquals("*", mask.card("1"));
    }

    // ===== 字符串 =====

    @Test
    @DisplayName("字符串：补位/截取/分割/替换/正则/判空")
    void strs() {
        assertEquals("007", str.padLeft("7", 3, "0"));
        assertEquals("A  ", str.padRight("A", 3, " "));
        assertTrue(str.isBlank("  "));
        assertFalse(str.isNotBlank(null));
        assertEquals("abc", str.truncate("abcdef", 3));
        // 按位取子串：左起从 1 计（银行域定义口径）
        assertEquals("234", str.substring("12345", 2, 4));
        assertEquals(3, str.split("a,,b", ",").size());
        assertEquals("a|b", str.join(java.util.List.of("a", "b"), "|"));
        assertEquals("a-b", str.replace("a_b", "_", "-"));
        assertEquals("a#b#", str.regexReplace("a1b2", "\\d", "#"));
        assertEquals("123", str.regexFind("abc123def", "\\d+"));
        assertEquals(2, str.regexFindAll("a1b2", "\\d").size());
        assertEquals("123", str.regexGroup("acct=123", "acct=(\\d+)", 1));
        assertTrue(str.regexMatches("20260101", "\\d{8}"));
        assertEquals("abc", str.removeWhitespace(" a b c "));
        assertEquals("AB", str.upper("ab"));
        assertEquals("ba", str.reverse("ab"));
    }

    // ===== 报文转换 =====

    @Test
    @DisplayName("报文转换：JSON↔XML、定长拆分/组装、分隔符、KV")
    void payloads() {
        String xml = payload.jsonToXml("{\"acct\":\"6222\",\"amt\":100}");
        assertTrue(xml.contains("<acct>6222</acct>"), "XML 应含字段: " + xml);
        String json = payload.xmlToJson("<request><acct>6222</acct></request>");
        assertTrue(json.contains("\"acct\":\"6222\""), "JSON 应含字段: " + json);

        // 定长：acct 20 位 + name 10 位
        String fixed = "62220212345678901234张三      ";
        assertEquals("62220212345678901234", payload.jsonGet(payload.fixedToJson(fixed, "acct:20;name:10"), "/acct"));
        assertEquals("张三", payload.jsonGet(payload.fixedToJson(fixed, "acct:20;name:10"), "/name"));
        // 组装：默认左对齐右补空格；数字域用 jsonToFixedPadded 左补零（两种口径都要验）
        String built = payload.jsonToFixed("{\"acct\":\"123\",\"name\":\"张三\"}", "acct:5;name:4");
        assertEquals("123  " + "张三  ", built, "默认应右补空格");
        String zero = payload.jsonToFixedPadded("{\"acct\":\"123\",\"name\":\"张三\"}", "acct:5;name:4", "0", false);
        // 注意：jsonToFixedPadded 的填充口径是【整次调用统一】（所有域同字符同方向），
        // 非按域——混合填充（acct 左补零 + name 右补空格）用两次调用拼，或等后续按域规格
        assertEquals("00123" + "00张三", zero, "指定 0 应整次左补零");
        // 超宽截断（定长域不允许超宽）
        assertEquals("12345", payload.jsonToFixed("{\"a\":\"123456\"}", "a:5"));

        assertEquals("B", payload.jsonGet(payload.delimToJson("A,B,C", ",", "a,b,c"), "/b"));
        assertEquals("A,B,C", payload.jsonToDelim("{\"a\":\"A\",\"b\":\"B\",\"c\":\"C\"}", ",", "a,b,c"));
        assertEquals("v1", payload.jsonGet(payload.kvToJson("k1=v1|k2=v2", "|", "="), "/k1"));
        assertEquals("k1=v1|k2=v2", payload.jsonToKv("{\"k1\":\"v1\",\"k2\":\"v2\"}", "|", "="));

        assertThrows(IllegalArgumentException.class, () -> payload.fixedToJson("x", "bad-spec"));
        assertThrows(IllegalArgumentException.class, () -> payload.fixedToJson("x", "a:0"));
    }

    // ===== 缓存 =====

    @Test
    @DisplayName("缓存：TTL 过期、incr 原子性、remove/expire/snapshot")
    void cache() throws Exception {
        CacheTools cache = new CacheTools();
        cache.put("k", "v");
        assertEquals("v", cache.getString("k"));
        assertTrue(cache.has("k"));

        cache.put("short", "x", 1);
        assertTrue(cache.has("short"));
        Thread.sleep(1100);
        assertNull(cache.get("short"), "TTL 到期应不可见");
        assertFalse(cache.has("short"));

        assertEquals(1L, cache.incr("c"));
        assertEquals(2L, cache.incr("c"));
        assertEquals(7L, cache.incr("c", 5));
        assertEquals(7L, cache.incr("c", 0));
        assertTrue(cache.incr("c") == 8L);

        cache.put("d", "v");
        assertTrue(cache.remove("d"));
        assertFalse(cache.remove("d"));

        cache.put("e", "v");
        assertTrue(cache.expire("e", 1));
        assertFalse(cache.expire("nope", 1));

        assertEquals(3, cache.snapshot().size(), "存活键应为 k/c/e（short 已过期、d 已删）");
        cache.clear();
        assertEquals(0, cache.size());
    }

    @Test
    @DisplayName("缓存：并发自增不丢计数（原子性有牙）")
    void cacheConcurrentIncr() throws Exception {
        CacheTools cache = new CacheTools();
        int threads = 8;
        int perThread = 200;
        Thread[] ts = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            ts[i] = new Thread(() -> {
                for (int j = 0; j < perThread; j++) {
                    cache.incr("hot");
                }
            });
            ts[i].start();
        }
        for (Thread t : ts) {
            t.join();
        }
        assertEquals((long) threads * perThread, cache.incr("hot", 0),
            "并发自增应无丢失（CAS 重试）");
    }
}
