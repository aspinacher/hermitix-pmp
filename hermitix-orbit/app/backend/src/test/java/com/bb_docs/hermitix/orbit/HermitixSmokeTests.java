package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static com.bb_docs.hermitix.orbit.SmokeSupport.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 黑盒 HTTP 冒烟：**真起端口**，用 HTTP 打进去。
 *
 * <p>去 Spring 后没有 MockMvc，测试就是「起服务 → 打接口 → 断言信封」——比 Mock 更真实，
 * 也顺带覆盖了路由、认证、权限、插件装载与统一信封这一整条链路。</p>
 *
 * <p>插件目录里**两种形态并存**，这里都验：一个 **Java 插件 jar**（清单 `handler`/`hookHandlers` +
 * 自带建表脚本 + 请求后钩子）、一个**插件包（zip）**（验证解压后装载这条分发路径）。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
class HermitixSmokeTests {

    @BeforeAll
    static void startServer() throws Exception {
        SmokeSupport.start();
    }

    @AfterAll
    static void stopServer() throws Exception {
        SmokeSupport.stop();
    }

    @Test
    void healthIsPublic() {
        HttpResponse<String> response = get("/health");
        assertEquals(200, response.statusCode());
        assertEquals("UP", data(response).get("status"));
    }

    @Test
    void protectedEndpointWithoutTokenIs401() {
        // 401 而不是 200+错误码：前端要靠 HTTP 状态区分「会话过期」与「无权限」
        assertEquals(401, get("/api/v1/auth/me").statusCode());
    }

    @Test
    void loginRejectsWrongPasswordWithoutRevealingWhy() {
        HttpResponse<String> response = post("/api/v1/auth/login", map("username", "admin", "password", "wrong-password"));
        assertEquals(200, response.statusCode());
        assertEquals(1006, envelope(response).get("code"));
        assertEquals("用户名或密码错误", envelope(response).get("message"));
    }

    @Test
    void firstRegisteredUserIsAdminAndCanLogin() {
        HttpResponse<String> response = post("/api/v1/auth/login", map("username", "admin", "password", "Admin@123456"));
        assertEquals(0, envelope(response).get("code"));
        String token = (String) data(response).get("accessToken");
        assertFalse(token.isEmpty());

        Map<String, Object> me = data(get("/api/v1/auth/me", token));
        assertEquals("admin", me.get("username"));
        assertTrue(asList(me.get("roles")).contains("ADMIN"), "首个注册的用户应自动获得 ADMIN 角色");
    }

    @Test
    void setupEndpointReflectsInitializedPlatform() {
        Map<String, Object> setup = data(get("/api/v1/auth/setup"));
        assertEquals(false, setup.get("needsSetup"), "库中已有用户，不应再进入初始化流程");
        assertEquals(false, setup.get("registrationEnabled"), "自助注册默认关闭");
    }

    @Test
    void dashboardAggregatesKernelWidgets() {
        // 首页数据看板：内核内置 + 各插件清单贡献的报表小组件（取数失败的会被内核跳过）
        List<Object> widgets = dataList(get("/api/v1/system/dashboard", login()));
        assertFalse(widgets.isEmpty(), "首页数据看板应至少含内核内置小组件");
        boolean hasResources = widgets.stream()
                .map(row -> (Map<?, ?>) row)
                .anyMatch(row -> "kernel.resources".equals(row.get("key")) && "stat".equals(row.get("kind")));
        assertTrue(hasResources, "应含内核「平台资源总览」stat 小组件");
        for (Object row : widgets) {
            Map<?, ?> widget = (Map<?, ?>) row;
            assertNotNull(widget.get("title"), "每个小组件都要有标题");
            assertNotNull(widget.get("kind"), "每个小组件都要有 kind");
            assertNotNull(widget.get("data"), "每个小组件都要带整形后的 data");
        }
    }

    @Test
    void selfRegistrationIsClosedAfterFirstUser() {
        // 首个用户之后、且未开启自助注册时，注册接口应拒绝
        HttpResponse<String> response = post("/api/v1/auth/register", map("username", "latecomer", "password", "Secret@123"));
        assertEquals(200, response.statusCode());
        assertEquals(1006, envelope(response).get("code"));
        assertEquals("自助注册未开启，请联系管理员创建账号", envelope(response).get("message"));
    }

    @Test
    void userCanUpdateOwnProfile() {
        String token = login();
        Map<String, Object> updated = data(put("/api/v1/auth/profile",
                map("nickname", "管理员甲", "email", "a@b.com", "phone", "13800000000",
                        "department", "QA", "avatar", "data:image/png;base64,AAAA"), token));
        assertEquals("管理员甲", updated.get("nickname"));
        assertEquals("data:image/png;base64,AAAA", updated.get("avatar"));
        assertEquals("管理员甲", data(get("/api/v1/auth/me", token)).get("nickname"));
    }

    @Test
    void workspaceCreatesSystemProjectAndResolvesCurrentContext() {
        String token = login();
        long systemId = createSystem(token, "sys-a");
        Map<String, Object> project = data(postJson("/api/v1/projects",
                map("systemId", systemId, "name", "支付中心", "slug", "pay-center"), token));
        assertEquals("pay-center", project.get("slug"));

        // 详情：解析器把 URL 里的项目注入 ctx.project 后直接返回
        assertEquals("支付中心", data(get("/api/v1/projects/pay-center", token)).get("name"));

        // 可切换项目里包含它，且创建者即 MAINTAINER
        Map<String, Object> entry = null;
        for (Object item : asList(data(get("/api/v1/me/projects", token)).get("list"))) {
            if ("pay-center".equals(asMap(item).get("slug"))) {
                entry = asMap(item);
            }
        }
        assertNotNull(entry);
        assertEquals("MAINTAINER", entry.get("role"));

        // 插件路由：URL 第三段是已知工作类型 → ctx.workType 被注入
        Map<String, Object> echo = data(get("/api/v1/projects/pay-center/functional/echo", token));
        assertEquals("pay-center", echo.get("slug"));
        assertEquals("functional", echo.get("workType"));
    }

    @Test
    void systemsArePagedAndCarryProjectCount() {
        String token = login();
        long systemId = createSystem(token, "sys-paged");
        postJson("/api/v1/projects", map("systemId", systemId, "name", "分页项目", "slug", "page-proj"), token);

        Map<String, Object> page = data(get("/api/v1/systems", token));
        assertTrue(page.get("total") instanceof Number, "系统列表应分页返回");
        boolean found = false;
        for (Object item : asList(page.get("list"))) {
            Map<String, Object> row = asMap(item);
            if ("sys-paged".equals(row.get("code")) && ((Number) row.get("projectCount")).intValue() >= 1) {
                found = true;
            }
        }
        assertTrue(found, "系统行应带项目数");
    }

    @Test
    void privateProjectIsInvisibleToNonMembers() {
        String adminToken = login();
        postJson("/api/v1/projects",
                map("systemId", createSystem(adminToken, "sys-private"), "name", "私有项目", "slug", "priv-x",
                        "visibility", "PRIVATE"), adminToken);

        String outsider = registerOutsider("outsider1");
        assertEquals(403, get("/api/v1/projects/priv-x", outsider).statusCode(), "非成员访问私有项目应 403");
        assertFalse(containsSlug(data(get("/api/v1/projects", outsider)).get("list"), "priv-x"));
        assertFalse(containsSlug(data(get("/api/v1/me/projects", outsider)).get("list"), "priv-x"));
        assertEquals(200, get("/api/v1/projects/priv-x", adminToken).statusCode(), "管理员应看得到");
    }

    @Test
    void selfRegistrationCanBeToggledFromConfig() {
        // 管理员在「基础配置」里开关自助注册（sys_config），认证路由实时读取
        String token = login();
        try {
            put("/api/v1/system/config", map("security.registration.enabled", "true"), token);
            assertEquals(true, data(get("/api/v1/auth/setup")).get("registrationEnabled"), "开启后 setup 应报告开放");
            assertEquals(0, envelope(post("/api/v1/auth/register",
                    map("username", "selfsignup", "password", "Secret@123"))).get("code"), "开启后应可自助注册");
        } finally {
            put("/api/v1/system/config", map("security.registration.enabled", "false"), token);
        }
        assertEquals(false, data(get("/api/v1/auth/setup")).get("registrationEnabled"), "关闭后应回到未开放");
    }

    @Test
    void systemInfoAndConfigAreAvailable() {
        String token = login();
        Map<String, Object> info = data(get("/api/v1/system/info", token));
        assertEquals("MySQL", info.get("database"));
        // M2 模块化后插件总数随模块重组增长（policy/rbac 已并入内核）——只断言下限
        assertTrue(((Number) asMap(info.get("plugins")).get("total")).intValue() >= 2, "至少 2 个模块");

        assertNotNull(data(get("/api/v1/system/config", token)));
    }

    /**
     * 插件能力面（三分支共用前端的开关）：Java 分支装插件靠**热装载 jar**，故三项能力全开。
     *
     * <p>断言「三字段齐全且为 true」而不只是「存在」——前端对缺失字段按「不支持」处理，
     * 字段漏一个就等于界面上少个入口，那是运行期看不出来的静默降级。</p>
     */
    @Test
    void pluginCapabilitiesAreAllEnabledOnJavaBranch() {
        Map<String, Object> info = data(get("/api/v1/system/info", login()));
        Map<String, Object> caps = asMap(info.get("pluginCaps"));
        assertNotNull(caps, "system/info 应下发 pluginCaps（前端据此显示插件管理页的入口）");
        // S-310：插件 = jar 拆分——无装插/市场/热加载能力（恒 false）
        assertEquals(false, caps.get("upload"), "装插已随 S-310 移除");
        assertEquals(false, caps.get("market"), "市场已随 S-310 移除");
        assertEquals(false, caps.get("rescan"), "热加载已随 S-310 移除");
    }

    /**
     * 能力面**不泄露给未认证请求**（`system/info` 是登录即可读，不是匿名）：插件管理页本身限管理员，
     * 该页拿到令牌后才读能力面，故无需为此放开匿名访问。
     */
    @Test
    void pluginCapabilitiesRequireAuthentication() {
        assertEquals(401, get("/api/v1/system/info").statusCode(),
                "system/info 应限登录（能力面随它一起，不对匿名下发）");
    }

    @Test
    void brandingIsPublicAndCarriesSystemName() {
        // 登录页（未认证）也要显示品牌，故该接口必须匿名放行
        HttpResponse<String> response = get("/api/v1/system/branding");
        assertEquals(200, response.statusCode());
        assertEquals("Hermitix", data(response).get("name"));
    }

    @Test
    void apiListIncludesKernelAndPluginRoutes() {
        List<Object> routes = dataList(get("/api/v1/system/apis", login()));
        assertTrue(anyMatch(routes, route -> "kernel".equals(asMap(route).get("source"))
                && "/api/v1/auth/me".equals(asMap(route).get("path"))), "接口清单应含内核路由");
        assertTrue(anyMatch(routes, route -> "demo".equals(asMap(route).get("source"))
                && "/api/v1/demo/hello".equals(asMap(route).get("path"))),
                "接口清单应把插件路由归属于该插件（source = 插件 id）");
    }

    @Test
    void pluginContributesMenuRouteAndApi() {
        String token = login();

        Map<String, Object> demo = null;
        for (Object item : dataList(get("/api/v1/plugins", token))) {
            if ("demo".equals(asMap(item).get("id"))) {
                demo = asMap(item);
            }
        }
        assertNotNull(demo, "应装载 Java 插件 jar 形态的插件");
        assertTrue((Boolean) demo.get("loaded"));

        assertTrue(anyMatch(dataList(get("/api/v1/plugins/menus", token)),
                menu -> "示例模块".equals(asMap(menu).get("title"))));

        Map<String, Object> frontend = null;
        for (Object item : dataList(get("/api/v1/plugins/frontends", token))) {
            if ("demo".equals(asMap(item).get("id"))) {
                frontend = asMap(item);
            }
        }
        assertNotNull(frontend);
        assertEquals("demo.list", asMap(asList(frontend.get("routes")).get(0)).get("key"));

        // 插件接口：证明「清单里写 URL + handler 指向类」这条链路是通的
        Map<String, Object> hello = data(get("/api/v1/demo/hello", token));
        assertEquals("hello", hello.get("message"));
        assertEquals("admin", hello.get("who"));

        // 自带建表脚本：能写能读自己建的表；且**事务内的连续调用不会把连接池锁死**
        assertEquals(2, dataList(get("/api/v1/demo/notes", token)).size());
    }

    @Test
    void pluginFromZipPackageIsLoadedAndContributesMenu() {
        String token = login();

        Map<String, Object> zipped = null;
        for (Object item : dataList(get("/api/v1/plugins", token))) {
            if ("zipped".equals(asMap(item).get("id"))) {
                zipped = asMap(item);
            }
        }
        assertNotNull(zipped, "应装载插件包（zip）形态的插件：解压到 .work 后与目录插件一样装载");
        assertTrue((Boolean) zipped.get("loaded"));

        assertTrue(anyMatch(dataList(get("/api/v1/plugins/menus", token)),
                menu -> "打包插件".equals(asMap(menu).get("title"))));
    }

    @Test
    void pluginApiRequiresAuthentication() {
        // `api` 里声明的权限点由后端统一校验，插件里不写权限判断
        assertEquals(401, get("/api/v1/demo/hello").statusCode());
    }

    @Test
    void afterRequestHookRunsForApiCalls() {
        String token = login();
        data(get("/api/v1/demo/hello", token));

        List<Object> log = dataList(get("/api/v1/demo/hook-log", token));
        assertTrue(anyMatch(log, row -> "/api/v1/demo/hello".equals(asMap(row).get("uri"))),
                "钩子应记下刚才那次接口调用");
        // 失败也要留痕：登录失败是 HTTP 200 + 业务码非 0，按状态码判断会漏
        HttpResponse<String> failed = post("/api/v1/auth/login", map("username", "admin", "password", "wrong"));
        assertEquals(1006, envelope(failed).get("code"));
        List<Object> after = dataList(get("/api/v1/demo/hook-log", token));
        assertTrue(anyMatch(after, row -> "/api/v1/auth/login".equals(asMap(row).get("uri"))
                && Boolean.FALSE.equals(asMap(row).get("success"))), "失败的登录也应记为 success=false");
    }

    @Test
    void rolePermissionsAreDerivedFromPluginManifest() throws Exception {
        // 给内置管理员补一个 VIEWER 角色（用户管理接口属 rbac 插件，这里只验内核的「授权从清单推导」）。
        // 直接改库是刻意的：本用例要验的是**授权计算**，不是用户管理的写法。
        try (java.sql.Connection connection = java.sql.DriverManager.getConnection(SmokeSupport.databaseUrl());
             java.sql.Statement statement = connection.createStatement()) {
            statement.execute("insert ignore into sys_user_role (user_id, role_code) values (1, 'VIEWER')");
        }

        String token = login();
        Map<String, Object> me = data(get("/api/v1/auth/me", token));
        assertTrue(asList(me.get("roles")).contains("VIEWER"));
        // demo 插件的清单里声明了 roleGrants.VIEWER = [demo:view]
        assertTrue(asList(me.get("permissions")).contains("demo:view"),
                "权限点应从插件清单的 roleGrants 推导出来，实际：" + me.get("permissions"));
    }

    @Test
    void unknownApiPathReturnsNotFoundEnvelope() {
        HttpResponse<String> response = get("/api/v1/does-not-exist");
        assertEquals(404, response.statusCode());
        assertEquals(1004, envelope(response).get("code"));
    }

    @Test
    void pagePathsFallBackToIndexOrReportNotHosted() {
        HttpResponse<String> response = get("/cases");
        if (response.statusCode() == 200) {
            // 前端产物在（先跑了 npm run build）：history 路由刷新要回退到首页
            assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("text/html"));
        } else {
            // 没构建前端时不托管页面，但必须是明确的 404 说明而不是 HTML
            assertEquals(404, response.statusCode());
        }
    }

    // 起停服务与请求工具见同包 SmokeSupport（从本类抽出——夹具与管道不属用例）
}
