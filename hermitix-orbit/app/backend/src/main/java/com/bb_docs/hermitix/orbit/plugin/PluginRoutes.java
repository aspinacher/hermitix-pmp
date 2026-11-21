package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.security.Authenticator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 插件相关路由。
 *
 * <p>分两类：**菜单与前端路由**是「登录即可」——宿主启动后要凭它渲染导航与挂路由；
 * **插件管理**（列表 / 启停 / 重载 / 菜单配置 / 权限树）限**平台管理员**（内核锚定的 `ADMIN` 角色，
 * `ctx.requireAdmin()`），因为它们会改变运行中的平台。</p>
 *
 * <p>菜单与前端路由**按调用者的权限点过滤**后再返回：没有权限的入口不下发，宿主也就不必猜。
 * ADMIN 视为全量（内核锚定）。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class PluginRoutes {

    private final PluginRegistry registry;
    private final PluginRuntime runtime;
    private final MenuConfigStore menuStore;

    public PluginRoutes(PluginRegistry registry, PluginRuntime runtime, MenuConfigStore menuStore) {
        this.registry = registry;
        this.runtime = runtime;
        this.menuStore = menuStore;
    }

    public void register(Router router) {
        // 管理面（列表 / 启停 / 重载 / 菜单配置 / 权限树）限**平台管理员**：它们会改变运行中的平台。
        // 判定用内核锚定的 `ADMIN` 角色（ctx.requireAdmin），不引用任何权限码——权限码由业务插件声明，
        // 内核用它判定就会「没有该插件时连管理员都进不来」的管理面自锁（见内核管理面设计 R1）。
        router.add("GET", "/api/v1/plugins",
                (ctx -> guard(ctx, registry.list())));
        router.add("GET", "/api/v1/plugins/menus",
                (ctx -> ctx.ok(registry.menusFor(ctx.user))));
        router.add("GET", "/api/v1/plugins/frontends",
                (ctx -> ctx.ok(registry.frontendsFor(ctx.user))));
        // 权限点树：与菜单/前端路由一样来自清单，因此由内核提供（rbac 只负责「谁有哪个角色」）
        router.add("GET", "/api/v1/permissions",
                (ctx -> guard(ctx, registry.permissionTree())));
        // 菜单配置：对清单贡献的菜单做平台级微调（改名/换图标/调顺序/隐藏）
        router.add("GET", "/api/v1/menu-config",
                (ctx -> guard(ctx, registry.menuConfig())));
        router.add("PUT", "/api/v1/menu-config", (ctx -> {
            ctx.requireAdmin();
            menuStore.replaceAll(asMenuList(ctx.request.bodyList()));
            return ctx.ok(registry.menuConfig());
        }));
        router.add("POST", "/api/v1/menu-config/reset", (ctx -> {
            ctx.requireAdmin();
            menuStore.reset();
            return ctx.ok(registry.menuConfig());
        }));
        // S-310：插件 = jar 拆分的构建产物——无热加载/动态装插/启停/市场；
        // 插件变更 = 重新构建 + 重新部署（进程重启），见 43 册简化设计。
    }

    /** 管理面只读接口的统一拦截 + 包信封：先要求平台管理员，再把数据放进成功信封。 */
    private static Map<String, Object> guard(ScriptContext context, Object data) {
        context.requireAdmin();
        return context.ok(data);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asMenuList(List<Object> bodyList) {
        return (List<Map<String, Object>>) (List<?>) (bodyList == null ? List.of() : bodyList);
    }

}
