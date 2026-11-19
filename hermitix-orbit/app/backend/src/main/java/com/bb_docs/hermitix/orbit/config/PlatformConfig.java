package com.bb_docs.hermitix.orbit.config;

import java.util.Locale;

/**
 * 平台配置：从环境变量读取、默认值兜底（默认内嵌 SQLite，零依赖可跑）。
 *
 * <p>去 Spring 后不再有 `application.yaml` + `@Value`/profile 那套——就是一个普通对象，
 * 需要哪些读哪些。字段为 public：等价的「属性」语义（Groovy 侧 `config.port` 与 Java 侧 `config.port`
 * 一致），测试可直接改字段覆盖。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class PlatformConfig {

    /** 取环境变量；**空串视为未设置**（与原来 Groovy 的 `?:` 真值语义一致）。 */
    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isEmpty() ? fallback : value;
    }

    /** 版本（打包时可用环境变量覆盖，`/system/info` 展示用） */
    public String version = env("APP_VERSION", "1.0.0");

    /** 构建时间（可选） */
    public String buildTime = System.getenv("APP_BUILD_TIME");

    /** 构建所对应的 git 提交（可选，构建期注入；「关于」页展示） */
    public String gitCommit = System.getenv("APP_GIT_COMMIT");

    /** 监听端口 */
    public int port = Integer.parseInt(env("SERVER_PORT", "8080"));

    /**
     * HTTP 引擎：`netty`（默认，规范 §4：boss/worker 分离、业务跑虚拟线程）/ `jetty`（回滚位）。
     *
     * <p>41 册 §2.3 的开关设计：两引擎共用同一条业务管线（{@code RequestHandler}），
     * 切换只换 I/O 适配层——出问题改环境变量即可整体回滚，不必回滚代码。</p>
     */
    public String serverEngine = env("SERVER_ENGINE", "netty");

    /**
     * JDBC URL：**必配**（P2 数据层迁移后平台不再内嵌库，未配置时启动失败并给出示例，见 Database）。
     *
     * <p>生产 `jdbc:mysql://host:3306/hermitix_orbit`（schema 钦定 `hermitix_orbit`）；
     * 测试轨 `jdbc:h2:file:…;MODE=MySQL;…`（h2 仅 test scope，规范 §1#6）。
     * `jdbc:sqlite` 已不支持（驱动移除，配置了会显式报错）。</p>
     */
    public String databaseUrl = env("DB_URL", null);

    /** 数据库用户名 */
    public String databaseUser = System.getenv("DB_USERNAME");

    /** 数据库口令 */
    public String databasePassword = System.getenv("DB_PASSWORD");

    /** 连接池上限（默认 10；池参数按内存保守配置，规范 §5） */
    public int poolSize = Integer.parseInt(env("DB_POOL_SIZE", "10"));

    /**
     * SQL 方言：迁移后恒为 `mysql`——生产 MySQL8 与测试轨 h2(MODE=MySQL) 跑同一套
     * MySQL 方言脚本（内核 `db/migration/V1…`、插件 `db/migration/Vn__*.sql` 与 `sql/*-mysql.sql`）。
     * 字段保留 public：插件运行时（PluginRuntime）按它选方言资源，测试亦可显式覆盖。
     */
    public String dialect = "mysql";

    /** JWT 签名密钥（HS256 至少 32 字节；生产必须用环境变量覆盖） */
    public String jwtSecret = env("JWT_SECRET", "hermitix-orbit-development-only-secret-change-me");

    /** 访问令牌有效期（秒），默认 2 小时 */
    public long jwtTtlSeconds = Long.parseLong(env("JWT_TTL_SECONDS", "7200"));

    /**
     * 自助注册的**默认值**（回落用）。
     *
     * <p>平台**没有内置管理员**：库中一个用户都没有时，注册入口始终放行，第一个注册的用户即为管理员
     * （授予内核锚定的 ADMIN 角色）——这是初始化方式。此后是否仍允许自助注册，由**基础配置**页上的开关
     * （`sys_config` 的 `security.registration.enabled`）决定；该项尚未设置时才用本环境变量作默认。</p>
     */
    public boolean registrationEnabled = Boolean.parseBoolean(env("REGISTRATION_ENABLED", "false"));

    /** 插件目录：其下每个子目录是一个插件（含 `plugin.json`）；不存在则不装载任何插件 */
    public String pluginDir = env("PLUGIN_DIR", "./build/plugins");

    /** 是否强制校验插件包签名（默认关闭；开启时必须配公钥） */
    public boolean pluginSignatureEnabled = Boolean.parseBoolean(env("PLUGIN_SIGNATURE_ENABLED", "false"));

    /** 插件包签名公钥（Base64 的 X.509 Ed25519 公钥）；私钥由发布侧保管 */
    public String pluginSignaturePublicKey = System.getenv("PLUGIN_SIGNATURE_PUBLIC_KEY");

    /** 是否启用插件机制（关闭后一个插件都不装载，用于验证「零插件形态」） */
    public boolean pluginEnabled = Boolean.parseBoolean(env("PLUGIN_ENABLED", "true"));

    /** 插件上传文件的存储根目录（压测脚本 / 参数化数据 / 扩展 jar 等）；`ctx.files` 用它 */
    public String uploadDir = env("UPLOAD_DIR", "./var/data/uploads");

    // ---------- 文件存储后端 ----------

    /** 文件存储后端：`local`（默认，落本机磁盘）/ `s3`（S3 兼容对象存储，**多实例共享**） */
    public String fileStore = env("FILE_STORE", "local").toLowerCase(Locale.ROOT);

    /** 对象存储端点，如 `http://rustfs:9000`（`FILE_STORE=s3` 时必填） */
    public String s3Endpoint = System.getenv("S3_ENDPOINT");

    /** 对象存储桶名 */
    public String s3Bucket = System.getenv("S3_BUCKET");

    /** 访问密钥 */
    public String s3AccessKey = System.getenv("S3_ACCESS_KEY");

    /** 访问密钥口令 */
    public String s3SecretKey = System.getenv("S3_SECRET_KEY");

    /** 区域（自建对象存储一般随意，签名里带上即可） */
    public String s3Region = env("S3_REGION", "us-east-1");

    /** 是否 path-style 寻址（路径里带桶名）；RustFS / MinIO 这类自建存储一般为 true */
    public boolean s3PathStyle = Boolean.parseBoolean(env("S3_PATH_STYLE", "true"));

    /** 前端产物目录：非空且存在时优先于 jar 内置的 `classpath:/static/`（便于运维替换页面） */
    public String webDir = System.getenv("WEB_DIR");

    /**
     * **跨源允许的来源**（S-232 P1：前后端分离部署）：逗号分隔；{@code *} = 全放行；空 = 不放行跨源。
     *
     * <p><b>与 {@code sys_config} 的 {@code cors.origins} 是同一件事的两个来源</b>：
     * 环境变量给**部署时**的初值（容器里最常改的是这个），配置项给**运行期**的可改性
     * （管理员在「基础配置」里改）。**两者取并集**——谁都能加，但**都收不紧**
     * （收紧要改环境变量或改配置项）。</p>
     */
    public String corsOrigins = System.getenv("CORS_ORIGINS");

    // ---------- 缓存后端 ----------

    /**
     * 缓存后端：留空用**进程内缓存**（默认，零依赖）；配 {@code redis://[:password@]host:port[/db]}
     * 则用 Redis（**多实例共享**，失效能跨实例同步）。连不上会在启动时降级为进程内缓存。
     */
    public String redisUrl = System.getenv("REDIS_URL");

    /** Redis 连接 / 读写超时（毫秒）：超时即按未命中处理，不拖慢请求 */
    public int redisTimeoutMs = Integer.parseInt(env("REDIS_TIMEOUT_MS", "2000"));

    /** 缓存键统一前缀：与他人共用同一个 Redis 实例时避免键冲突 */
    public String cacheKeyPrefix = env("CACHE_KEY_PREFIX", "hermitix-orbit:");

    // ---------- 访问日志 ----------

    /** 每个请求记一条访问日志（失败一条不落、成功按采样）；可由「基础配置」的 `log.access.enabled` 覆盖 */
    public boolean accessLogEnabled = Boolean.parseBoolean(env("ACCESS_LOG_ENABLED", "true"));

    /** 成功请求的日志级别（TRACE/DEBUG/INFO/WARN/ERROR；白名单外回落 INFO） */
    public String accessLogLevel = env("ACCESS_LOG_LEVEL", "INFO");

    /** 成功请求采样：每 N 条记 1 条；<=0 只记失败 */
    public int accessLogSample = Integer.parseInt(env("ACCESS_LOG_SAMPLE", "1"));
}
