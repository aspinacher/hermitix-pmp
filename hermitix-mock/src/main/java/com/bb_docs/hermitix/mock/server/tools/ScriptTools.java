package com.bb_docs.hermitix.mock.server.tools;

import java.nio.file.Path;

/**
 * 挡板脚本工具门面（Groovy 侧 {@code request.tools.<域>.<方法>(...)}）。
 *
 * <p>按**域**分组暴露（Groovy 属性访问 → getter），脚本里读起来即自解释：
 * <pre>{@code
 * request.tools.encode.base64("x")            // 编解码
 * request.tools.digest.md5("y")               // 摘要
 * request.tools.sm.sm3Hex("z")                // 国密
 * request.tools.random.digits(20)             // 随机
 * request.tools.date.now("yyyyMMdd")          // 日期
 * request.tools.amount.toChinese("1.23")      // 金额
 * request.tools.mask.card("6222...")          // 脱敏
 * request.tools.str.padLeft("7", 3, "0")      // 字符串
 * request.tools.payload.fixedToJson(...)      // 报文转换
 * request.tools.params.csv("d.csv").next()    // 参数化
 * request.tools.cache.incr("k")               // 组级缓存
 * request.tools.db("jdbc:h2:mem:x").query(..) // 数据库
 * request.tools.redis.at("127.0.0.1",6379)    // Redis
 * request.tools.http.get("http://...")        // 出站 HTTP
 * }</pre>
 *
 * <p>生命周期：实例**挂在 Group 上**（缓存/连接池组内闭环），组重建/卸载时
 * {@link #close()} 释放数据库与 Redis 连接池。设计见《平台公共/13-脚本工具库》。
 */
public final class ScriptTools implements AutoCloseable {

    private final Codecs encode = new Codecs();
    private final Digests digest = new Digests();
    private final Cryptos crypto = new Cryptos();
    private final SmCrypto sm = new SmCrypto();
    private final Randoms random = new Randoms();
    private final Dates date = new Dates();
    private final Amounts amount = new Amounts();
    private final Masks mask = new Masks();
    private final Strs str = new Strs();
    private final Payloads payload = new Payloads();
    private final CacheTools cache = new CacheTools();
    private final Parameters params;
    private final DbFactory db;
    private final RedisTools redis = new RedisTools();
    private final HttpOut http = new HttpOut();
    private final TcpOut tcp = new TcpOut();

    /**
     * @param paramsBaseDir 参数化文件的根目录（相对路径在此之下解析；null → 相对 CWD 的 files/）
     * @param driverLoader  JDBC 驱动类加载器（组私有 lib/ 里的驱动；null → 应用类加载器）
     */
    public ScriptTools(Path paramsBaseDir, ClassLoader driverLoader) {
        this.params = new Parameters(paramsBaseDir);
        this.db = new DbFactory(driverLoader != null ? driverLoader : getClass().getClassLoader());
    }

    public Codecs getEncode() { return encode; }

    public Digests getDigest() { return digest; }

    public Cryptos getCrypto() { return crypto; }

    public SmCrypto getSm() { return sm; }

    public Randoms getRandom() { return random; }

    public Dates getDate() { return date; }

    public Amounts getAmount() { return amount; }

    public Masks getMask() { return mask; }

    public Strs getStr() { return str; }

    public Payloads getPayload() { return payload; }

    public CacheTools getCache() { return cache; }

    public Parameters getParams() { return params; }

    public DbFactory getDb() { return db; }

    public RedisTools getRedis() { return redis; }

    public HttpOut getHttp() { return http; }

    /** 出站 TCP（发字节收字节；银行前置/中间件的裸 TCP 接口）。 */
    public TcpOut getTcp() { return tcp; }

    /** 组卸载/重建时释放持有外部资源的部件（数据库/Redis 连接池）。 */
    @Override
    public void close() {
        db.close();
        redis.close();
    }
}
