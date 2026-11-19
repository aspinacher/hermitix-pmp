package com.bb_docs.hermitix.orbit;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.config.SysConfigOverrides;
import com.bb_docs.hermitix.orbit.data.CacheStore;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LayoutStore;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.ProjectConfigStore;
import com.bb_docs.hermitix.orbit.data.SchemaInitializer;
import com.bb_docs.hermitix.orbit.data.ScopedFileStores;
import com.bb_docs.hermitix.orbit.data.SwitchableCacheStore;
import com.bb_docs.hermitix.orbit.data.SwitchableFileStore;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.plugin.EventInvoker;
import com.bb_docs.hermitix.orbit.plugin.HookInvoker;
import com.bb_docs.hermitix.orbit.policy.PolicyEnforcer;
import com.bb_docs.hermitix.orbit.policy.PolicyEngine;
import com.bb_docs.hermitix.orbit.plugin.PluginInstaller;
import com.bb_docs.hermitix.orbit.plugin.PluginLoader;
import com.bb_docs.hermitix.orbit.plugin.PluginMarket;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.plugin.PluginRoutes;
import com.bb_docs.hermitix.orbit.plugin.PluginRuntime;
import com.bb_docs.hermitix.orbit.plugin.PluginSignatureVerifier;
import com.bb_docs.hermitix.orbit.plugin.TaskScheduler;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.security.Authenticator;
import com.bb_docs.hermitix.orbit.security.JwtService;
import com.bb_docs.hermitix.orbit.security.ProjectResolver;
import com.bb_docs.hermitix.orbit.security.ProjectRoleStore;
import com.bb_docs.hermitix.orbit.security.RoleAuthorities;
import com.bb_docs.hermitix.orbit.security.RolePermissionStore;
import com.bb_docs.hermitix.orbit.web.AccessLog;
import com.bb_docs.hermitix.orbit.web.CorsPolicy;
import com.bb_docs.hermitix.orbit.web.KernelRoutes;
import com.bb_docs.hermitix.orbit.web.LayoutRoutes;
import com.bb_docs.hermitix.orbit.web.RequestHandler;
import com.bb_docs.hermitix.orbit.web.SchedulerRoutes;
import com.bb_docs.hermitix.orbit.web.SseHub;
import com.bb_docs.hermitix.orbit.web.StaticFiles;
import com.bb_docs.hermitix.orbit.web.SystemRoutes;
import com.bb_docs.hermitix.orbit.server.JettyServer;
import com.bb_docs.hermitix.orbit.server.NettyHttpServer;
import com.bb_docs.hermitix.orbit.server.OrbitServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;
import java.io.File;
/**
 * 平台启动入口（去 Spring Boot 后的 `main`）。
 *
 * <p>没有容器、没有注解扫描、没有自动装配——**全部手工 `new`，依赖一眼可见**。装配顺序即方法里的六步：
 * 建库建表 → 配置与基建 → 授权与认证 → 内核路由 → 插件运行时 → 请求管线与 HTTP 引擎。</p>
 *
 * <p>各步的细节分别落在 {@link SchemaInitializer} / {@link SysConfigOverrides} / {@link KernelRoutes} 等协作类里；
 * 本类只保留「按序装配」这条主线。与 `main` 分开的 {@link #start} 便于测试：传临时库与插件目录，
 * 拿到实际端口跑黑盒 HTTP 断言。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public final class HermitixApplication {

    private static final Logger log = LoggerFactory.getLogger(HermitixApplication.class);

    private HermitixApplication() {
    }

    public static void main(String[] args) throws Exception {
        OrbitServer server = start(new PlatformConfig());
        // 起完服务后驻留：Netty 线程已守护化，主线程挂起等信号；SIGTERM/SIGINT 时优雅停机（端口同步释放）
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                server.stop();
            } catch (Exception ex) {
                log.warn("停机异常：{}", ex.getMessage());
            } finally {
                latch.countDown();
            }
        }, "orbit-shutdown"));
        latch.await();
    }
    /**
     * 装配并启动，返回**已启动**的 {@link OrbitServer}（测试结束时 `server.stop()`）。
     *
     * @param config 平台配置（端口、库、插件目录等）
     * @return 已启动的平台服务（引擎由 {@code SERVER_ENGINE} 决定）
     */
    public static OrbitServer start(PlatformConfig config) throws Exception {
        ObjectMapper json = new ObjectMapper();

        // 1) 建库 + 内核建表（不预置账号：无内置管理员，首个注册用户即管理员）
        Database database = new Database(config);
        SchemaInitializer.initialize(database, config);

        // 2) 配置与基建：关联组件地址可被「基础配置」覆盖；缓存 / 文件存储可换后端、可降级
        SystemConfigStore configStore = new SystemConfigStore(database);
        MenuConfigStore menuStore = new MenuConfigStore(database);
        SysConfigOverrides.apply(config, configStore);
        SystemRoutes.applyLocale(configStore);   // 时区/日期格式（H-14）随启动装配
        // 缓存 / 文件存储包在**可运行期切换**的委托里：基础配置改了后端开关 / 地址即时重建，不必重启
        CacheStore cache = new SwitchableCacheStore(config, configStore);
        // 文件存储：全局后端（可运行期切换）之上再包一层**按项目解析**——项目配了自己的对象存储就走项目，
        // 否则回落全局（见 ScopedFileStores）。请求管线据此给 ctx.files 注入项目后端。
        SwitchableFileStore globalFileStore = new SwitchableFileStore(config, configStore);
        ProjectConfigStore projectConfigStore = new ProjectConfigStore(database);
        ScopedFileStores scopedFiles = new ScopedFileStores(config, projectConfigStore, globalFileStore);
        JwtService jwt = new JwtService(config.jwtSecret, config.jwtTtlSeconds);

        // 3) 授权与认证（此刻插件还没装载，但这些对象持有 registry 引用，请求期读到的是装载后的结果）
        Router router = new Router();
        PluginRegistry registry = new PluginRegistry(configStore, menuStore, config.pluginEnabled);
        RoleAuthorities authorities = new RoleAuthorities(registry,
                new RolePermissionStore(new DataAccess(database), json, cache),
                new ProjectRoleStore(new DataAccess(database), registry, configStore));
        Authenticator authenticator = new Authenticator(database, authorities);

        // 4) 内核路由：先注册，之后的才归插件热加载管（运行时在内核路由之后取「记号」）
        // 4) 插件管理组件：先建对象（不启动），内核路由要靠它们描述**插件能力面**（system/info 的 pluginCaps）。
        //    装载仍放在插件路由注册之后（见步骤 5 末的 runtime.start()），保证「取记号」之前只有内核路由。
        PluginLoader loader = new PluginLoader(json);
        File pluginRoot = config.pluginDir == null || config.pluginDir.isEmpty() ? null : new File(config.pluginDir);
        PluginSignatureVerifier signatures = config.pluginSignatureEnabled
                ? new PluginSignatureVerifier(config.pluginSignaturePublicKey) : null;
        // 定时任务：调度器 + 其管理路由（路由须在 runtime.start() 取「记号」之前注册，否则会被插件热加载回滚）
        // SSE 广播中心：先建，注入事件总线（转发已发布事件）与请求处理器（建立长连接）
        SseHub sseHub = new SseHub(json);
        EventInvoker events = new EventInvoker(registry, loader, new DataAccess(database), sseHub);
        TaskScheduler scheduler = new TaskScheduler(registry, loader, new DataAccess(database), events);
        SchedulerRoutes.register(router, scheduler);

        PluginRuntime runtime = new PluginRuntime(router, database, loader, registry, config.dialect,
                pluginRoot, signatures);
        PluginInstaller installer = new PluginInstaller(runtime, registry, json, pluginRoot, signatures);
        PluginMarket market = new PluginMarket(installer, registry, configStore);

        // 5) 内核路由：先注册，之后的才归插件热加载管（运行时在内核路由之后取「记号」）。
        //    传插件管理组件只为**描述能力面**——零插件 / 未配置插件目录时它们照样在，能力面恒为「不支持」。
        //    布局方案（S-58）：布局是数据——出厂默认方案先种进库，再注册布局端点（catalog / active / 方案 CRUD）。
        LayoutStore layoutStore = new LayoutStore(database);
        LayoutRoutes layoutRoutes = new LayoutRoutes(layoutStore, registry, new DataAccess(database));
        layoutRoutes.seedBuiltin();
        KernelRoutes.register(router, config, database, configStore, registry, installer, market, runtime,
                cache, scopedFiles, projectConfigStore, jwt, authenticator, layoutRoutes);

        // 6) 插件管理路由（装插件的入口不能依赖插件自己），再扫描装载
        new PluginRoutes(registry, runtime, menuStore, installer, market).register(router);
        runtime.start();
        scheduler.start();

        // 6) 请求管线（认证 → 路由 → 权限 → 处理器 → 统一信封）+ 钩子 / 事件 / 静态托管 → 起 HTTP 引擎
        HookInvoker hooks = new HookInvoker(registry, loader, new DataAccess(database));
        PolicyEngine policyEngine = new PolicyEngine(new DataAccess(database));
        PolicyEnforcer policyEnforcer = new PolicyEnforcer(policyEngine, new DataAccess(database));
        StaticFiles staticFiles = new StaticFiles(config.webDir);
        // **跨源访问**（S-232 P1：前后端分离部署）：来源＝环境变量 CORS_ORIGINS ∪ sys_config 的
        // cors.origins（取并集——见 CorsPolicy.mergedLive 的说明：两种来源都只能加、不能收）。
        // **每次请求重读**⇒ 管理员改完配置**即时生效**，不必重启（与平台多数配置同口径）。
        CorsPolicy cors = CorsPolicy.mergedLive(
                () -> config.corsOrigins,
                () -> configStore.get("cors.origins"));
        RequestHandler requestHandler = new RequestHandler(router, database, json, jwt, authenticator,
                authorities, staticFiles, hooks, policyEnforcer, new ProjectResolver(new DataAccess(database)),
                scopedFiles, events, cache, sseHub,
                new AccessLog(config.accessLogEnabled, config.accessLogLevel, config.accessLogSample),
                cors);
        // SERVER_ENGINE 开关（41 册 §2.3）：netty=默认引擎（规范 §4）；jetty=回滚位——
        // 依赖与装配完整保留，环境变量切回即整体回滚；稳态后再按方案退役。
        OrbitServer server = switch (config.serverEngine) {
            case "netty" -> NettyHttpServer.start(config.port, requestHandler);
            case "jetty" -> JettyServer.start(config.port, requestHandler);
            default -> throw new IllegalArgumentException(
                    "未知 SERVER_ENGINE：" + config.serverEngine + "（可用：netty / jetty）");
        };
        log.info("Hermitix 已启动：http://localhost:{}（引擎：{}，页面托管：{}）",
                server.port(), config.serverEngine, staticFiles.available());
        return server;
    }

    /** 实际监听端口（测试里传 0 让系统分配时用得上）。 */
    public static int realPort(OrbitServer server) {
        return server.port();
    }
}
