package com.bb_docs.hermitix.mock.server.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 脚本工具库重能力测试（《平台公共/13》T2/T3/T4/T6）：国密与通用加解密、
 * 参数化（CSV/JSON/YAML/内嵌）、数据库（H2 内存库全链）。
 *
 * <p>国密断言用**标准向量**（SM3(abc) 是 GB/T 32905 公开向量）；
 * 加解密一律 round-trip + 反向（错密钥/篡改必须失败）——正反两侧都测。
 */
class ScriptToolsInfraTest {

    private final SmCrypto sm = new SmCrypto();
    private final Cryptos crypto = new Cryptos();

    @Test
    @DisplayName("SM3：GB/T 32905 标准向量 abc 与中文")
    void sm3StandardVector() {
        assertEquals("66c7f0f462eeedd9d1f2d46bdc10e4e24167c4875cf2f7a2297da02b8f4ba8e0",
            sm.sm3Hex("abc"), "SM3(abc) 标准向量");
        assertEquals(sm.sm3Hex("abc"), sm.sm3Hex("abc"), "同输入同输出");
        assertNotEquals(sm.sm3Hex("abc"), sm.sm3Hex("abd"));
        assertEquals(sm.sm3Base64("abc"), sm.sm3Base64("abc"));
        String zh = sm.sm3Hex("中文");
        assertEquals(64, zh.length(), "SM3 输出应为 32 字节 hex");
        assertTrue(zh.matches("[0-9a-f]{64}"));
        assertNotEquals(sm.sm3Hex("abc"), zh);
    }

    @Test
    @DisplayName("SM4：CBC+PKCS7 round-trip；错密钥/篡改必须失败（反向有牙）")
    void sm4RoundTrip() {
        String key = "0123456789abcdeffedcba9876543210";
        String iv = "000102030405060708090a0b0c0d0e0f";
        String plain = "国密 SM4 测试，含中文";

        String cipherHex = sm.sm4EncryptHex(key, iv, plain);
        assertNotEquals(plain, cipherHex);
        assertEquals(plain, sm.sm4DecryptHex(key, iv, cipherHex), "round-trip 应还原");

        String otherIv = "0f0e0d0c0b0a09080706050403020100";
        assertNotEquals(cipherHex, sm.sm4EncryptHex(key, otherIv, plain));
        // CBC 错 IV 只破坏首个分组，PKCS7 填充常常仍合法——正确语义是【解出的是错文】：
        // 填充校验失败（可能发生）同样算没解出原文，故断言【不等于原文】而非【必抛异常】
        String wrongIvPlain = null;
        try {
            wrongIvPlain = sm.sm4DecryptHex(key, otherIv, cipherHex);
        } catch (Exception ignored) {
            // 填充校验失败路径
        }
        assertNotEquals(plain, wrongIvPlain, "错 IV 不应还原出原文");

        assertEquals(plain, sm.sm4DecryptHex(key, null, sm.sm4EncryptHex(key, null, plain)),
            "空 IV 应等价全零 IV");
        assertEquals(plain, sm.sm4DecryptBase64(key, iv, sm.sm4EncryptBase64(key, iv, plain)));
        assertThrows(IllegalArgumentException.class, () -> sm.sm4EncryptHex("00", iv, plain));
    }

    @Test
    @DisplayName("SM2：签名验签 + 加密解密 round-trip；篡改/错密钥必须失败")
    void sm2SignAndEncrypt() {
        Map<String, String> kp = sm.sm2GenerateKeyPair();
        String priv = kp.get("privateKey");
        String pub = kp.get("publicKey");
        assertEquals(64, priv.length(), "私钥 hex 应为 32 字节");
        assertEquals(130, pub.length(), "未压缩公钥 hex 应为 65 字节");
        assertTrue(pub.startsWith("04"), "未压缩点应以 04 开头");

        String data = "acct=6222&amt=100.00";
        String sig = sm.sm2Sign(priv, data);
        assertTrue(sm.sm2Verify(pub, data, sig), "正确签名应通过");
        assertFalse(sm.sm2Verify(pub, data + "x", sig), "篡改数据应验签失败");

        String cipher = sm.sm2Encrypt(pub, "hello-sm2");
        assertEquals("hello-sm2", sm.sm2Decrypt(priv, cipher), "SM2 round-trip 应还原");
        Map<String, String> other = sm.sm2GenerateKeyPair();
        assertThrows(Exception.class, () -> sm.sm2Decrypt(other.get("privateKey"), cipher),
            "错私钥解密应失败（密钥协商失配确定性抛错）");
        assertThrows(IllegalArgumentException.class, () -> sm.sm2Encrypt("deadbeef", "x"),
            "非法公钥应明确失败");
    }

    @Test
    @DisplayName("AES：CBC/ECB round-trip；错密钥失败；RSA 签名验签 + 加解密")
    void aesAndRsa() {
        String key = "0123456789abcdeffedcba9876543210";
        String iv = "000102030405060708090a0b0c0d0e0f";
        String plain = "AES 测试";
        assertEquals(plain, crypto.aesDecryptBase64(key, iv, crypto.aesEncryptBase64(key, iv, plain)));
        assertEquals(plain, crypto.aesEcbDecryptBase64(key, crypto.aesEcbEncryptBase64(key, plain)));
        String wrongKeyPlain = null;
        try {
            wrongKeyPlain = crypto.aesDecryptBase64(
                "ffffffffffffffffffffffffffffffff", iv, crypto.aesEncryptBase64(key, iv, plain));
        } catch (Exception ignored) {
            // 填充校验失败（大概率）也算没解出原文
        }
        assertNotEquals(plain, wrongKeyPlain, "错密钥不应还原出原文");
        assertThrows(IllegalArgumentException.class, () -> crypto.aesEncryptBase64("00", iv, plain));

        Map<String, String> rsa = crypto.rsaGenerateKeyPair(2048);
        String sig = crypto.rsaSign(rsa.get("privateKey"), "order=1");
        assertTrue(crypto.rsaVerify(rsa.get("publicKey"), "order=1", sig));
        assertFalse(crypto.rsaVerify(rsa.get("publicKey"), "order=2", sig));
        assertEquals("secret", crypto.rsaDecrypt(rsa.get("privateKey"),
            crypto.rsaEncrypt(rsa.get("publicKey"), "secret")));
    }

    @Test
    @DisplayName("参数化：CSV（引号/中文）、JSON、YAML、内嵌；轮转与随机取样")
    void parameters() throws Exception {
        Path base = Files.createTempDirectory("tools-params");
        // 用文本块写夹具：引号/换行/中文都无需转义（避免转义地狱）
        Files.writeString(base.resolve("cards.csv"), """
            acct,holder,amt
            6222021234567890,"张三,李四",100.00
            6222029999999999,王五,200.50
            """, StandardCharsets.UTF_8);
        Files.writeString(base.resolve("rows.json"), """
            [{"a":"1","b":"x"},{"a":"2","b":"y"}]
            """, StandardCharsets.UTF_8);
        Files.writeString(base.resolve("rows.yaml"), """
            - a: 1
              b: x
            - a: 2
              b: y
            """, StandardCharsets.UTF_8);

        Parameters params = new Parameters(base);
        ParamSet csv = params.csv("cards.csv");
        assertEquals(2, csv.size());
        assertEquals("6222021234567890", csv.row(0).get("acct"));
        assertEquals("张三,李四", csv.row(0).get("holder"), "引号内逗号应保留");
        assertEquals("6222021234567890", csv.next().get("acct"));
        assertEquals("6222029999999999", csv.next().get("acct"));
        assertEquals("6222021234567890", csv.next().get("acct"), "到末尾应回卷");
        assertTrue(csv.random().containsKey("acct"));
        assertEquals(2, csv.all().size());
        assertTrue(csv.rowJson(0).contains("acct"));

        assertEquals(2, params.json("rows.json").size());
        assertEquals(2, params.yaml("rows.yaml").size());
        assertEquals("2", params.yaml("rows.yaml").row(1).get("a"));
        assertEquals(1, params.inlineCsv("""
            a,b
            1,2
            """).size(), "内嵌 CSV");
        assertEquals(1, params.fromJsonText("""
            {"rows":[{"a":"1"}]}
            """).size(), "包裹形态");

        assertThrows(SecurityException.class, () -> params.csv("../outside.csv"), "路径逃逸应拒做");
        assertThrows(IllegalArgumentException.class, () -> params.csv(""));
        assertThrows(IllegalStateException.class, () -> params.csv("missing.csv"));
        assertThrows(IndexOutOfBoundsException.class, () -> params.csv("cards.csv").row(9));
        assertThrows(IllegalArgumentException.class, () -> params.fromJsonText("[1,2,3]"));
    }

    @Test
    @DisplayName("数据库：H2 内存库建表/插入/查询/更新/批量/单值；关池")
    void databaseWithH2() {
        DbFactory factory = new DbFactory(getClass().getClassLoader());
        try {
            String url = "jdbc:h2:mem:tools_test_" + UUID.randomUUID().toString().replace("-", "")
                + ";DB_CLOSE_DELAY=-1";
            Db db = factory.at(url);
            assertTrue(db.ping(), "H2 内存库应可连通");
            db.execute("create table account (id identity primary key, acct varchar(32), amt decimal(12,2))");
            assertEquals(1, db.update("insert into account (acct, amt) values (?, ?)", "6222", new BigDecimal("100.00")));
            assertEquals(1, db.update("insert into account (acct, amt) values (?, ?)", "6333", new BigDecimal("200.50")));

            List<Map<String, Object>> rows = db.query("select acct, amt from account order by acct");
            assertEquals(2, rows.size());
            assertEquals("6222", rows.get(0).get("acct"));
            assertEquals("6333", rows.get(1).get("acct"));
            assertEquals(2, rows.get(0).keySet().size(), "列序/列数应按 SQL 声明");

            Map<String, Object> one = db.queryOne("select acct from account where acct = ?", "6222");
            assertNotNull(one);
            assertEquals("6222", one.get("acct"));
            assertNull(db.queryOne("select acct from account where acct = ?", "nope"));
            assertEquals("6222", db.queryValue("select acct from account where acct = ?", "6222"));

            assertEquals(1, db.update("update account set amt = ? where acct = ?",
                new BigDecimal("999.99"), "6222"));

            int[] batch = db.batchUpdate("insert into account (acct, amt) values (?, ?)",
                List.of(new Object[]{"7001", new BigDecimal("1.00")},
                    new Object[]{"7002", new BigDecimal("2.00")}));
            assertEquals(2, batch.length);
            assertEquals(4, db.query("select * from account").size());

            assertThrows(IllegalStateException.class, () -> db.query("select * from no_such_table"),
                "SQL 错误应抛出（不静默）");
            assertEquals(1, factory.poolCount(), "同一 URL 应复用池");
        } finally {
            factory.close();
        }
    }
}
