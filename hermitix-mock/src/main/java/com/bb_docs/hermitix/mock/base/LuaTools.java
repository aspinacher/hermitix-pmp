package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.tools.Amounts;
import com.bb_docs.hermitix.mock.server.tools.Codecs;
import com.bb_docs.hermitix.mock.server.tools.Cryptos;
import com.bb_docs.hermitix.mock.server.tools.Dates;
import com.bb_docs.hermitix.mock.server.tools.Digests;
import com.bb_docs.hermitix.mock.server.tools.HttpOut;
import com.bb_docs.hermitix.mock.server.tools.Masks;
import com.bb_docs.hermitix.mock.server.tools.Payloads;
import com.bb_docs.hermitix.mock.server.tools.Randoms;
import com.bb_docs.hermitix.mock.server.tools.ScriptTools;
import com.bb_docs.hermitix.mock.server.tools.SmCrypto;
import com.bb_docs.hermitix.mock.server.tools.Strs;

import java.util.Map;

/**
 * Lua 脚本工具库门面（《平台公共/13》）：**扁平全局函数** {@code tools:xxx(...)}。
 *
 * <p>形态理由（沿用 {@link LuaApi} 的教训）：luaj 的 Java 对象方法查找有多处墙，
 * 故 Lua 侧不做「域分组对象桥」，只暴露**一层扁平方法**——入参/返回只收
 * {@code String / number / boolean}，跨语言边界最简单可靠。
 *
 * <pre>{@code
 * function execute()
 *   local serial = tools:digits(20)
 *   local now    = tools:timestamp()
 *   local mac    = tools:sm3Hex("a=1&b=2")
 *   htext(tools:base64(serial) .. "|" .. now .. "|" .. mac)
 * end
 * }</pre>
 *
 * <p>无状态能力用共享实例；有状态能力（缓存/参数化）取当前请求携带的
 * {@link ScriptTools}（由 {@code Transaction.invokeEntry} 注入）——**须在交易中执行**。
 */
public final class LuaTools {

    private static final Codecs CODECS = new Codecs();
    private static final Digests DIGESTS = new Digests();
    private static final Cryptos CRYPTOS = new Cryptos();
    private static final SmCrypto SM = new SmCrypto();
    private static final Randoms RANDOMS = new Randoms();
    private static final Dates DATES = new Dates();
    private static final Amounts AMOUNTS = new Amounts();
    private static final Masks MASKS = new Masks();
    private static final Strs STRS = new Strs();
    private static final Payloads PAYLOADS = new Payloads();
    private static final HttpOut HTTP = new HttpOut();
    private static final com.bb_docs.hermitix.mock.server.tools.TcpOut TCP =
        new com.bb_docs.hermitix.mock.server.tools.TcpOut();

    public LuaTools() {
    }

    /** 取当前交易的组级工具实例（缓存/参数化/出站资源在它上面）。 */
    private static ScriptTools ctx() {
        RequestContext r = LuaApi.currentRequest();
        ScriptTools tools = r == null ? null : r.getTools();
        if (tools == null) {
            throw new IllegalStateException("工具库未注入：Lua 脚本须在交易执行中调用 tools:*（测试须构造带 tools 的上下文）");
        }
        return tools;
    }

    // ===== 编解码 =====

    public String base64(String s) { return CODECS.base64(s); }

    public String base64Decode(String s) { return CODECS.base64Decode(s); }

    public String hex(String s) { return CODECS.hexText(s); }

    public String urlEncode(String s) { return CODECS.urlEncode(s); }

    public String urlDecode(String s) { return CODECS.urlDecode(s); }

    // ===== 摘要 =====

    public String md5(String s) { return DIGESTS.md5(s); }

    public String sha1(String s) { return DIGESTS.sha1(s); }

    public String sha256(String s) { return DIGESTS.sha256(s); }

    public String hmacSha256(String key, String s) { return DIGESTS.hmacSha256(key, s); }

    public String crc32(String s) { return DIGESTS.crc32(s); }

    // ===== 随机 =====

    public String uuid() { return RANDOMS.uuid(); }

    public String digits(int n) { return RANDOMS.digits(n); }

    public String alnum(int n) { return RANDOMS.alnum(n); }

    public long intBetween(int min, int max) { return RANDOMS.intBetween(min, max); }

    // ===== 日期 =====

    public String now(String pattern) { return DATES.now(pattern); }

    public String today() { return DATES.today(); }

    public String timestamp() { return DATES.timestamp(); }

    public String plusDays(String datetime, String pattern, int days) {
        return DATES.plusDays(datetime, pattern, days);
    }

    // ===== 金额 =====

    public long toFen(String yuan) { return AMOUNTS.toFen(yuan); }

    public String toYuan(long fen) { return AMOUNTS.toYuan(fen); }

    public String toChinese(String yuan) { return AMOUNTS.toChinese(yuan); }

    // ===== 脱敏 =====

    public String maskCard(String s) { return MASKS.card(s); }

    public String maskPhone(String s) { return MASKS.phone(s); }

    public String maskIdCard(String s) { return MASKS.idCard(s); }

    public String maskName(String s) { return MASKS.name(s); }

    // ===== 字符串 =====

    public String padLeft(String s, int width, String pad) { return STRS.padLeft(s, width, pad); }

    public String padRight(String s, int width, String pad) { return STRS.padRight(s, width, pad); }

    public String trim(String s) { return STRS.trim(s); }

    public String upper(String s) { return STRS.upper(s); }

    public String lower(String s) { return STRS.lower(s); }

    public String replace(String s, String search, String replacement) {
        return STRS.replace(s, search, replacement);
    }

    // ===== 加解密与国密 =====

    public String sm3Hex(String s) { return SM.sm3Hex(s); }

    public String sm4EncryptHex(String keyHex, String ivHex, String plain) {
        return SM.sm4EncryptHex(keyHex, ivHex, plain);
    }

    public String sm4DecryptHex(String keyHex, String ivHex, String cipherHex) {
        return SM.sm4DecryptHex(keyHex, ivHex, cipherHex);
    }

    public String sm2Sign(String privateKeyHex, String data) { return SM.sm2Sign(privateKeyHex, data); }

    public boolean sm2Verify(String publicKeyHex, String data, String sigBase64) {
        return SM.sm2Verify(publicKeyHex, data, sigBase64);
    }

    public String sm2Encrypt(String publicKeyHex, String plain) { return SM.sm2Encrypt(publicKeyHex, plain); }

    public String sm2Decrypt(String privateKeyHex, String cipherBase64) {
        return SM.sm2Decrypt(privateKeyHex, cipherBase64);
    }

    public String aesEncryptBase64(String keyHex, String ivHex, String plain) {
        return CRYPTOS.aesEncryptBase64(keyHex, ivHex, plain);
    }

    public String aesDecryptBase64(String keyHex, String ivHex, String cipherBase64) {
        return CRYPTOS.aesDecryptBase64(keyHex, ivHex, cipherBase64);
    }

    // ===== 报文转换 =====

    public String jsonToXml(String json) { return PAYLOADS.jsonToXml(json); }

    public String xmlToJson(String xml) { return PAYLOADS.xmlToJson(xml); }

    public String fixedToJson(String text, String spec) { return PAYLOADS.fixedToJson(text, spec); }

    public String jsonToFixed(String json, String spec) { return PAYLOADS.jsonToFixed(json, spec); }

    public String kvToJson(String text, String recordSep, String kvSep) {
        return PAYLOADS.kvToJson(text, recordSep, kvSep);
    }

    public String delimToJson(String text, String delimiter, String names) {
        return PAYLOADS.delimToJson(text, delimiter, names);
    }

    // ===== 缓存 / 参数化 / 出站 =====

    public void cachePut(String key, String value, long ttlSeconds) {
        ctx().getCache().put(key, value, ttlSeconds);
    }

    public String cacheGet(String key) { return ctx().getCache().getString(key); }

    public long cacheIncr(String key) { return ctx().getCache().incr(key); }

    public void cacheDel(String key) { ctx().getCache().remove(key); }

    /** 参数化：取某行某字段（Lua 侧不返回 Map——跨语言边界只传字符串）。 */
    public String csvField(String relativePath, int rowIndex, String field) {
        Map<String, String> row = ctx().getParams().csv(relativePath).row(rowIndex);
        return row.get(field);
    }

    /** 参数化：CSV 行数。 */
    public int csvRowCount(String relativePath) {
        return ctx().getParams().csv(relativePath).size();
    }

    public String httpGet(String url) { return HTTP.get(url).body; }

    /** 出站 TCP（文本形态：按长度读回）。 */
    public String tcpSend(String host, int port, String payload, int expectedBytes) {
        return TCP.sendText(host, port, payload, expectedBytes, 0);
    }

    public String httpPostJson(String url, String json) { return HTTP.postJson(url, json).body; }
}
