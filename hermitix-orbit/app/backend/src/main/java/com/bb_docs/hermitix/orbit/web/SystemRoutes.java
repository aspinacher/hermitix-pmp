package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.common.BuildInfo;
import com.bb_docs.hermitix.orbit.common.Timestamps;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.config.SensitiveConfigGuard;
import com.bb_docs.hermitix.orbit.data.CacheStore;
import com.bb_docs.hermitix.orbit.data.ScopedFileStores;
import com.bb_docs.hermitix.orbit.data.Reloadable;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.plugin.PluginRuntime;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 系统相关路由（平台内核）：健康检查、连通性探针、系统状态、基础配置。
 *
 * <p>这些描述的是**平台本身**，因此不依赖任何插件——零插件时首页与系统状态页照常可用。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class SystemRoutes {

    private final PlatformConfig config;
    private final Database database;
    private final SystemConfigStore configStore;
    private final PluginRegistry plugins;
    /** 插件安装链：有它才能「上传安装」插件包（能力面 {@code pluginCaps.upload}）。 */

    /** 插件运行时：它的 {@code reload()} 是否真的扫盘（能力面 {@code pluginCaps.rescan}）。 */
    private final PluginRuntime runtime;
    /** 缓存后端：系统状态页据此显示 Redis 是否启用；亦是**可运行期切换**的后端 */
    private final CacheStore cache;
    /** 文件存储后端：**按项目解析**（全局可运行期切换；项目配了自有存储走项目）——保存基础配置时重载 */
    private final ScopedFileStores fileStore;
    private final long startedAt = System.currentTimeMillis();

    /** 平台地址（S-232 P1 分离部署）：apiBase 按 X-Forwarded-* 推导（与 SSO 回跳一处定义）；
     * frontendBase 读 sys_config 的 {@code platform.frontendBase}（缺省空 = 同源，分享链接语义不变）。 */
    private Map<String, Object> endpoints(ScriptContext ctx) {
        Object frontendBase = configStore.get("platform.frontendBase");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("apiBase", Requests.deriveBase(ctx));
        result.put("frontendBase", frontendBase == null ? "" : frontendBase.toString());
        return result;
    }

    public SystemRoutes(PlatformConfig config, Database database, SystemConfigStore configStore,
                        PluginRegistry plugins,
                        PluginRuntime runtime, CacheStore cache, ScopedFileStores fileStore) {
        this.config = config;
        this.database = database;
        this.configStore = configStore;
        this.plugins = plugins;
        this.runtime = runtime;
        this.cache = cache;
        this.fileStore = fileStore;
    }

    public void register(Router router) {
        // 健康检查与探针必须匿名：否则容器 / 负载均衡探活会被 401 挡掉
        router.addPublic("GET", "/health", (ctx -> {
            // 除存活外，**自报构建指纹**（运行中 jar 的 sha256）：部署侧拿它与宿主产物的
            // sha256 核对，用来发现「镜像里跑的不是刚构建的那一份」（见 BuildInfo 的说明）。
            Map<String, Object> health = new LinkedHashMap<>();
            health.put("status", "UP");
            health.put("version", config.version);
            health.put("buildHash", BuildInfo.jarSha256());
            return ctx.ok(health);
        }));
        router.addPublic("GET", "/api/v1/system/ping", (ctx -> {
            Map<String, Object> row = new com.bb_docs.hermitix.orbit.data.SystemStore(ctx.db.database()).pingRow();
            return ctx.ok(Map.of("pong", row == null ? null : row.get("one")));
        }));
        router.add("GET", "/api/v1/system/info", (ctx -> ctx.ok(systemInfo())));
        // 指标（Prometheus 文本格式）：给 Grafana 的 Prometheus 数据源抓。**匿名**——与 /health 同理，
        // 探活/抓取不该被 401 挡；量也不敏感（都是计数与内存），容器网络里只对内网暴露。
        router.addPublic("GET", "/api/v1/system/metrics", (ctx -> metrics()));
        // Grafana 集成配置（给前端拼 iframe）：地址/面板 uid，登录即可读（不含任何密钥）
        router.add("GET", "/api/v1/system/grafana", (ctx -> ctx.ok(grafana())));
        // 品牌（系统名称 / Logo）：**登录页这类未认证界面**也要展示，故匿名放行——只含展示信息，无密钥
        router.addPublic("GET", "/api/v1/system/branding", (ctx -> ctx.ok(branding())));
        // **平台地址下发**（S-232 P1 分离部署）：前端据此区分「后端基地址」与「前端基地址」，
        // 不再一律拼 window.location.origin（webhook 这类语义上是后端的 URL 会拼到前端域名上）。
        router.addPublic("GET", "/api/v1/system/endpoints", (ctx -> ctx.ok(endpoints(ctx))));
        // 接口清单：读实时路由表（内核 + 插件），供宿主的「接口清单」页展示——实现即文档，不会漂移
        router.add("GET", "/api/v1/system/apis", (ctx -> ctx.ok(router.describe())));
        // 契约（OpenAPI 3）：由**实时路由表**自动导出，供外部工具 / 契约测试 / SDK 生成消费。
        // 「实现即文档」——路由（含插件启停）一改，导出即变；另由 `--task api_doc` 落盘到 docs/06_接口参考/openapi.json。
        router.add("GET", "/api/v1/system/openapi.json", (ctx -> OpenApiDoc.export(router.describe())));
        // S-15「数据库落表校验」受控只读口：冒烟用「响应回了 id 的行确实在库里」防写接口**静默失败**
        // （接口回成功、库里没行，业务读接口的断言再全也是假绿）。裁决（2026-10-30 §10 / 2026-11-06
        // 内核边界）：不给冒烟工具链引 sqlite 驱动直连库，走这条 HTTP 只读口。**受控三要素**：
        // 平台管理员专用（requireAdmin）· 表名单限裁决的 4 张核心写接口表（白名单外 1001）·
        // 只按 id 回查有效行（is_deleted = 0），不接受任意 SQL。
        router.add("GET", "/api/v1/system/db-check/{table}/{id}", (ctx -> ctx.ok(dbCheck(ctx))));
        // 读配置：登录即可——系统名称与首页欢迎语要展示给所有人（不含任何密钥）
        router.add("GET", "/api/v1/system/config", (ctx -> ctx.ok(configStore.all())));

        // ── S-43：配置中心（类型化 schema + 按页签批量读写；25 册 §13 接口细化）──
        // schema：键→kind/scope 元数据，数据而非代码（resources/config/config-schema.json，
        // 与前端 configSections.ts 同源生成）——前端据此渲染控件，杜绝文本框乱填。
        router.add("GET", "/api/v1/config/schema", (ctx -> ctx.ok(ConfigSchemaCatalog.sections())));
        // 按 section 批量读：只返回该页签字段的键值（缺省=保留语义的读侧）
        router.add("GET", "/api/v1/config", (ctx -> {
            String section = ctx.request.param("section", null);
            Map<String, String> all = configStore.all();
            if (section == null || section.isBlank()) {
                return ctx.ok(all);
            }
            Map<String, Object> filtered = new LinkedHashMap<>();
            for (Map<String, Object> field : ConfigSchemaCatalog.fieldsOf(section)) {
                String key = String.valueOf(field.get("key"));
                filtered.put(key, all.get(key));
            }
            return ctx.ok(filtered);
        }));
        // 按 section 批量写：**缺省=保留**（只写传入的键，不整块替换）；同一敏感键自检
        router.add("PUT", "/api/v1/config", (ctx -> {
            ctx.requireAdmin();
            Map<String, String> values = new LinkedHashMap<>();
            ctx.request.body().forEach((key, value) -> values.put(key, value == null ? null : value.toString()));
            List<String> violations = SensitiveConfigGuard.check(values, database);
            if (!violations.isEmpty()) {
                return ctx.error(1001, "配置未保存：" + String.join("；", violations));
            }
            configStore.putAll(values);
            return ctx.ok(configStore.all());
        }));
        router.add("PUT", "/api/v1/system/config", (ctx -> {
            // 写配置会改变平台呈现，限平台管理员（内核锚定的 ADMIN 角色，不引用权限码）
            ctx.requireAdmin();
            Map<String, String> values = new LinkedHashMap<>();
            ctx.request.body().forEach((key, value) -> values.put(key, value == null ? null : value.toString()));
            // 敏感键形状自检（S-170）：挡掉「把平台登录账号填进外部系统凭据键」——
            // 2026-11-01 就是这样把 5 对键写成 admin，导致存储/邮件/样本汇三域静默全坏。
            // **拒写而非降级**：错误值一旦进库即生效，降级（只 warn）等于事故原样重演。
            List<String> violations = SensitiveConfigGuard.check(values, database);
            if (!violations.isEmpty()) {
                return ctx.error(1001, "配置未保存：" + String.join("；", violations));
            }
            // 存储 / 缓存后端的开关与地址**即时生效**（不必重启）：重建后端委托。
            // **S-170：探活不过会让 fileStore.reload() 抛错**（拒绝启用错误凭据），
            // 那时值已经落库——所以**必须在写之前**先取回原值，失败时才能还原。
            // （曾把快照取在 putAll 之后，拍到的是新值 → diff 恒空 → 回滚成了空操作，
            //   坏凭据照样留在库里。顺序不能反。）
            java.util.Map<String, String> beforeWrite = new java.util.LinkedHashMap<>(configStore.all());
            configStore.putAll(values);
            applyLocale(configStore);   // 时区/日期格式即时生效（H-14）
            boolean rejected = false;
            String rejectReason = null;
            if (cache instanceof Reloadable reloadableCache) {
                try {
                    reloadableCache.reload();
                } catch (RuntimeException ex) {
                    rejected = true;
                    rejectReason = ex.getMessage();
                }
            }
            if (!rejected) {
                try {
                    fileStore.reload();
                } catch (RuntimeException ex) {
                    rejected = true;
                    rejectReason = ex.getMessage();
                }
            }
            if (rejected) {
                // 回滚本次写入：只回写「本次动过、且值变了」的键，别把别人并发的修改也冲掉
                java.util.Map<String, String> rollback = new java.util.LinkedHashMap<>();
                for (Map.Entry<String, String> entry : values.entrySet()) {
                    String oldValue = beforeWrite.get(entry.getKey());
                    if (!java.util.Objects.equals(oldValue, entry.getValue())) {
                        rollback.put(entry.getKey(), oldValue);
                    }
                }
                if (!rollback.isEmpty()) {
                    configStore.putAll(rollback);
                }
                return ctx.error(1001, "配置未启用：" + rejectReason + "（已还原为原值）");
            }
            return ctx.ok(configStore.all());
        }));

        // ── S-129「提示文本可配置」（22 册）：界面提示文案的逐键覆盖——键留代码、覆盖值进数据 ──
        // bundle / export 两条字面路由必须先于 {key} 注册（路由表顺序匹配，先命中先赢）。
        // bundle **登录即可**（前端启动 / 路由切换拉覆盖包）；其余 requireAdmin（口径对齐本类 PUT /system/config）。
        router.add("GET", "/api/v1/system/hint-texts/bundle", HintTextRoutes::bundle);
        router.add("GET", "/api/v1/system/hint-texts/export", HintTextRoutes::exportRows);
        router.add("GET", "/api/v1/system/hint-texts", HintTextRoutes::list);
        router.add("PUT", "/api/v1/system/hint-texts/{key}", HintTextRoutes::upsert);
        router.add("DELETE", "/api/v1/system/hint-texts/{key}", HintTextRoutes::deleteByKey);
    }

    /**
     * S-15：按 id 回查一行（落表校验）。返回 {@code {found, row}}——**found=false 不是错误**
     * （code 仍 0、row 为 null）：冒烟据此断言「写接口报成功 ⇒ 行真的在库里」；软删行同样
     * found=false（校验的是**有效行**，见 kernel.dbcheck.* 的 is_deleted = 0）。
     *
     * <p>**受控**三要素见路由注册处注释。静态方法：只依赖 {@code ctx}（管理员判定 / SQL 目录 /
     * 数据访问），不碰本类字段——单测可不经宿主装配直接驱动（ResetPasswordTests 同款真 SQLite 范式）。</p>
     */
    static Map<String, Object> dbCheck(ScriptContext ctx) {
        ctx.requireAdmin();
        String table = ctx.request.pathVar("table");
        String key = switch (table == null ? "" : table) {
            case "test_case" -> "kernel.dbcheck.test_case";
            case "defect" -> "kernel.dbcheck.defect";
            case "perf_scenario" -> "kernel.dbcheck.perf_scenario";
            case "perf_execution" -> "kernel.dbcheck.perf_execution";
            default -> null;
        };
        if (key == null) {
            throw ApiException.invalid("表「" + table + "」不在落表校验白名单（S-15：仅 test_case / defect / perf_scenario / perf_execution）");
        }
        long id;
        try {
            id = Long.parseLong(ctx.request.pathVar("id"));
        } catch (NumberFormatException e) {
            throw ApiException.invalid("id 必须是整数：" + ctx.request.pathVar("id"));
        }
        Map<String, Object> row = ctx.db.one(ctx.sql(key), List.of(id));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("found", row != null);
        payload.put("row", row);
        return payload;
    }

    /** 基础配置里的**本地化**键（H-14）。 */
    public static final String LOCALE_TIMEZONE = "locale.timezone";
    public static final String LOCALE_DATE_FORMAT = "locale.dateFormat";
    public static final String LOCALE_LANGUAGE = "locale.language";

    /**
     * 把基础配置的时区/日期格式应用到**全局时间出口** {@link Timestamps}（H-14）。
     *
     * <p>启动装配（{@code HermitixApplication}）与「保存基础配置」时都调——改了**即时生效**
     * （不必重启），只影响此后新生成的时间字符串，历史数据不回溯。</p>
     */
    public static void applyLocale(SystemConfigStore store) {
        Timestamps.configure(store.get(LOCALE_TIMEZONE), store.get(LOCALE_DATE_FORMAT));
    }

    /**
     * **Grafana 集成配置**（需求 10/12）：平台不自绘指标图，图表由 Grafana 呈现。
     *
     * <p>基础配置三项：`grafana.enabled`（开关）、`grafana.url`（Grafana 基址）、
     * `grafana.dashboard`（看板 uid）。未启用时前端**降级**为自带的统计块。</p>
     */
    private Map<String, Object> grafana() {
        boolean enabled = "true".equalsIgnoreCase(orDefault(configStore.get("grafana.enabled"), "false"))
                && !orDefault(configStore.get("grafana.url"), "").isEmpty();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", enabled);
        result.put("url", orDefault(configStore.get("grafana.url"), "").replaceAll("/+$", ""));
        result.put("dashboard", orDefault(configStore.get("grafana.dashboard"), "hermitix-orbit-overview"));
        // **两张看板**（平台自身 ≠ 测试记录，前端按 dashboard 分别嵌）：
        // · hermitix-orbit-platform（平台运营，Prometheus + MySQL）：平台指标 1/2/3 + 资源规模/活跃维度 21~26
        // · hermitix-orbit-overview（测试执行，MySQL + InfluxDB）：执行概览 4~7、测试记录详情 11/12/13、实时流 14/15/16
        // panels 是「名字 → 面板 id」的**全局**映射（两张看板 id 不重叠）；前端另用 dashboards 取各看板 uid。
        result.put("dashboards", Map.of(
                "platform", "hermitix-orbit-platform",
                "execution", "hermitix-orbit-overview"));
        result.put("panels", Map.ofEntries(
                Map.entry("platformScale", 1), Map.entry("platformUp", 2), Map.entry("platformJvm", 3),
                Map.entry("execOverview", 4), Map.entry("passRateTrend", 5),
                Map.entry("rtTrend", 6), Map.entry("recentFailures", 7),
                Map.entry("perfSamplers", 11), Map.entry("perfSummary", 12), Map.entry("perfTrend", 13),
                Map.entry("liveTps", 14), Map.entry("liveRt", 15), Map.entry("liveErrors", 16),
                Map.entry("resUsers", 21), Map.entry("resProjects", 22), Map.entry("resCases", 23),
                Map.entry("resDefects", 24), Map.entry("resExecByType", 25), Map.entry("resActiveUsers", 26),
                Map.entry("resOverview", 26)));
        return result;
    }

    /**
     * **指标**：Prometheus 文本格式（`text/plain`，**不套 JSON 信封**，见 {@code RawResponse}）。
     * 只报**内核自己知道**的量（用户 / 项目 / 插件 / JVM / 运行时长）——业务指标由各插件自己的表，
     * Grafana 经 **MySQL 数据源**直读（见 `docs/04_部署运维/04_可观测性.md`）。
     */
    private Object metrics() {
        long uptimeSeconds = (System.currentTimeMillis() - startedAt) / 1000;
        Runtime runtime = Runtime.getRuntime();
        List<Map<String, Object>> all = plugins.list();
        long enabled = all.stream().filter(row -> Boolean.TRUE.equals(row.get("enabled"))).count();
        // 用**文本块**写：Prometheus 的文本格式是一行一条，文本块里换行是字面量，不会被转义规则搞混
        String text = """
                # HELP hermitixorbit_up 平台存活（抓得到就是 1）
                # TYPE hermitixorbit_up gauge
                hermitixorbit_up 1
                # HELP hermitixorbit_uptime_seconds 运行时长（秒）
                # TYPE hermitixorbit_uptime_seconds counter
                hermitixorbit_uptime_seconds %d
                # HELP hermitixorbit_users 用户数（按启用状态）
                # TYPE hermitixorbit_users gauge
                hermitixorbit_users{enabled="true"} %d
                hermitixorbit_users{enabled="false"} %d
                # HELP hermitixorbit_projects 项目数
                # TYPE hermitixorbit_projects gauge
                hermitixorbit_projects %d
                # HELP hermitixorbit_plugins 插件数（按启停状态）
                # TYPE hermitixorbit_plugins gauge
                hermitixorbit_plugins{state="enabled"} %d
                hermitixorbit_plugins{state="disabled"} %d
                # HELP hermitixorbit_jvm_memory_bytes JVM 内存（used / max）
                # TYPE hermitixorbit_jvm_memory_bytes gauge
                hermitixorbit_jvm_memory_bytes{kind="used"} %d
                hermitixorbit_jvm_memory_bytes{kind="max"} %d
                """.formatted(
                uptimeSeconds,
                count(SqlCatalog.sql("kernel.metric.users.enabled")),
                count(SqlCatalog.sql("kernel.metric.users.disabled")),
                count(SqlCatalog.sql("kernel.metric.projects")),
                enabled,
                all.size() - enabled,
                runtime.totalMemory() - runtime.freeMemory(),
                runtime.maxMemory());
        return com.bb_docs.hermitix.orbit.spi.RawResponse.text(200, text);
    }

    /** 单个计数查询（表不存在等异常按 0——半装 / 零插件状态下指标不该把抓取搞挂）。 */
    private long count(String sql) {
        try {
            return database.count(sql);
        } catch (Exception ignored) {
            return 0;
        }
    }

    /** 品牌信息（系统名称 / Logo / 首页欢迎语）：登录页与页头共用，取不到用内置默认。 */
    private Map<String, Object> branding() {
        Map<String, Object> brand = new LinkedHashMap<>();
        brand.put("name", orDefault(configStore.get("system.name"), "Hermitix"));
        brand.put("logo", orDefault(configStore.get("system.logo"), ""));
        brand.put("welcome", orDefault(configStore.get("home.welcome"), ""));
        return brand;
    }

    /** 系统状态：版本、运行时长、数据库、Redis 与插件统计。 */
    private Map<String, Object> systemInfo() {
        List<Map<String, Object>> all = plugins.list();
        int enabled = 0;
        for (Map<String, Object> row : all) {
            if (Boolean.TRUE.equals(row.get("enabled"))) {
                enabled++;
            }
        }
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("version", config.version);
        info.put("buildTime", config.buildTime);
        info.put("gitCommit", config.gitCommit);
        info.put("startTime", startedAt);
        info.put("database", "MySQL");   // P2 迁移后唯一方言（MySQL8 生产 / h2 MODE=MySQL 测试）
        info.put("redisEnabled", "redis".equals(cache == null ? null : cache.backend()));
        info.put("cacheBackend", cache == null ? "none" : cache.backend());
        info.put("profiles", List.of(config.dialect));
        info.put("plugins", Map.of("total", all.size(), "enabled", enabled));
        // 插件版本清单（「关于」页逐插件展示）
        List<Map<String, Object>> pluginList = new ArrayList<>();
        for (Map<String, Object> row : all) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("id"));
            item.put("name", row.get("name"));
            item.put("version", row.get("version"));
            item.put("enabled", row.get("enabled"));
            pluginList.add(item);
        }
        info.put("pluginList", pluginList);
        // 依赖运行时（「关于」页）：JDK / JVM / 操作系统 / 运行时长
        info.put("jdkVersion", System.getProperty("java.version"));
        info.put("jvm", System.getProperty("java.vm.name") + " (" + System.getProperty("java.vendor") + ")");
        info.put("os", System.getProperty("os.name") + " " + System.getProperty("os.arch"));
        info.put("uptimeSec", (System.currentTimeMillis() - startedAt) / 1000);
        // 本地化（H-14）：生效中的时区 / 日期格式 / 语言（前端可据此展示与格式化）
        info.put("timezone", Timestamps.zoneId());
        info.put("dateFormat", Timestamps.pattern());
        info.put("language", orDefault(configStore.get(LOCALE_LANGUAGE), "zh-CN"));
        // 插件能力面（三分支同一份前端据此显示/隐藏入口，见插件管理页 PluginManage.tsx）
        info.put("pluginCaps", pluginCaps());
        // 构建指纹：与 /health 同一口径，便于页面上直接看到「这个实例跑的是哪份产物」
        info.put("buildHash", BuildInfo.jarSha256());
        return info;
    }

    /**
     * **插件能力面**：这个部署支持哪些插件操作——前端插件管理页据此显示 / 隐藏右上角的三个入口。
     *
     * <p>为什么由后端下发而不是前端按分支硬编码：三分支（Java / Go / Rust）共用**同一份前端代码**，
     * 而插件机制差别很大——Java 的插件是可热装载的 jar（上传安装 / 远程市场 / 重扫目录都成立），
     * Go / Rust 的插件**编译进二进制**（装插件 = 改代码 + 重新编译），那三个操作要么没有对应接口，
     * 要么（reload）是「能调通但没有效果」的假动作。能力面让「这个部署到底支持什么」由后端一句话说清。</p>
     *
     * <p>三个布尔齐全，缺一个前端即视为「没这能力」（保守方向：宁可少个按钮，不给点了报错的按钮）。</p>
     *
     * <p><b>这不是权限控制</b>：真正的门是 {@code PluginRoutes} 里那几个接口上的 {@code requireAdmin()}。
     * 能力面只影响 UI 可见性——撤掉它不会让上传安装变得更可访问。</p>
     */
    private Map<String, Object> pluginCaps() {
        Map<String, Object> caps = new LinkedHashMap<>();
        // S-310：插件 = jar 拆分——无装插/市场/热加载能力面（全部恒 false 或直接删除）
        caps.put("upload", false);
        caps.put("market", false);
        caps.put("rescan", false);
        return caps;
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

}
