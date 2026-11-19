package com.bb_docs.hermitix.orbit.router;

import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 配置驱动路由表：`方法 + 路径模式（支持 {var}）→ 处理函数`。
 *
 * <p>去 Spring 后不再由框架扫描注解建路由，而是**按配置注册**（内核路由来自代码/配置，
 * 插件路由来自 `plugin.json` 的 `api`）。匹配用路径模式（`{id}` 占位路径变量）。</p>
 *
 * <p>每条路由可带 `permission`：**权限在路由层声明、由请求处理器统一校验**，脚本里不再写权限判断
 * ——这样「哪些接口要什么权限」全在清单里一眼可见。</p>
 *
 * <p><b>迁移说明</b>：处理函数是 Java 函数式接口 {@link ApiHandler}；插件迁移期，Groovy 脚本会被
 * {@code PluginRuntime} 包成 {@code ApiHandler}，因此路由层不再感知脚本。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class Router {

    /** 一条路由：方法 + 原始路径 + 编译好的正则 + 变量名 + 处理函数 + 所需权限。 */
    public static class Route {
        public String method;
        public String path;
        public Pattern pattern;
        public List<String> varNames;
        /** 处理函数：普通接口是实现 {@link ApiHandler} 的实例；流式（SSE）接口是实现
         *  {@code spi.SseHandler} 的实例——请求处理器按类型分派。 */
        public Object handler;
        /** 所需权限码；null 表示登录即可（是否要求登录由请求处理器决定） */
        public String permission;
        /** 是否匿名放行（登录 / 健康检查这类入口） */
        public boolean anonymous;
        /** 来源：内核（`kernel`）或贡献该路由的插件 id（用于「接口清单」页归属展示） */
        public String source = "kernel";
    }

    private final List<Route> routes = new ArrayList<>();

    /** 注册一条「登录即可」的路由。 */
    public void add(String method, String path, ApiHandler handler) {
        add(method, path, handler, null);
    }

    /** 注册一条「登录即可」的路由；给了 permission 则要求该权限码。 */
    public void add(String method, String path, ApiHandler handler, String permission) {
        addRoute(method, path, handler, permission, false, "kernel");
    }

    /** 注册一条插件贡献的路由（带来源 id，供「接口清单」页展示归属）。 */
    public void addPlugin(String method, String path, Object handler, String permission, String source) {
        addRoute(method, path, handler, permission, false, source);
    }

    /** 注册一条**插件贡献、匿名放行**的路由（清单里 `"anonymous": true`）——如文档分享链接：未登录也能读。 */
    public void addPluginPublic(String method, String path, Object handler, String source) {
        addRoute(method, path, handler, null, true, source);
    }

    /** 注册一条**匿名放行**的路由（登录、健康检查这类不能要求登录的入口）。 */
    public void addPublic(String method, String path, ApiHandler handler) {
        addRoute(method, path, handler, null, true, "kernel");
    }

    private void addRoute(String method, String path, Object handler, String permission,
                          boolean anonymous, String source) {
        List<String> names = new ArrayList<>();
        StringBuilder regex = new StringBuilder("^");
        for (String segment : path.split("/")) {
            if (segment.isEmpty()) {
                continue;
            }
            if ("**".equals(segment)) {
                // 兜底尾巴：`/代理/{前缀}/**` 这类要接**任意层级**的路径（把剩余路径整体交给处理器）。
                // 尾巴整体进 `rest`（无尾巴时为 null），由处理器自己解析。
                names.add("rest");
                regex.append("(?:/(.*))?");
            } else if (segment.startsWith("{") && segment.endsWith("}")) {
                names.add(segment.substring(1, segment.length() - 1));
                regex.append("/([^/]+)");
            } else {
                regex.append('/').append(Pattern.quote(segment));
            }
        }
        regex.append('$');
        Route route = new Route();
        route.method = method.toUpperCase(Locale.ROOT);
        route.path = path;
        route.pattern = Pattern.compile(regex.toString());
        route.varNames = names;
        route.handler = handler;
        route.permission = permission;
        route.anonymous = anonymous;
        route.source = source;
        routes.add(route);
    }

    /**
     * 路由清单（供「接口清单」页）：方法 / 路径 / 所需权限 / 是否匿名 / 来源。
     *
     * <p>**读的是实时路由表**——插件启停、热加载后清单随之变化，不会出现「文档与实现对不上」。</p>
     */
    public List<Map<String, Object>> describe() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Route route : routes) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("method", route.method);
            item.put("path", route.path);
            item.put("permission", route.permission);
            item.put("anonymous", route.anonymous);
            item.put("source", route.source);
            result.add(item);
        }
        return result;
    }

    /** 匹配请求：命中返回 `[handler, pathVars, permission, anonymous]`，未命中返回 null。 */
    public Map<String, Object> match(String method, String path) {
        String upper = method.toUpperCase(Locale.ROOT);
        for (Route route : routes) {
            if (!route.method.equals(upper)) {
                continue;
            }
            var matcher = route.pattern.matcher(path);
            if (matcher.matches()) {
                Map<String, String> vars = new LinkedHashMap<>();
                for (int i = 0; i < route.varNames.size(); i++) {
                    vars.put(route.varNames.get(i), matcher.group(i + 1));
                }
                Map<String, Object> matched = new LinkedHashMap<>();
                matched.put("handler", route.handler);
                matched.put("pathVars", vars);
                matched.put("permission", route.permission);
                matched.put("anonymous", route.anonymous);
                return matched;
            }
        }
        return null;
    }

    /**
     * 当前路由条数，作为「记号」。
     *
     * <p>配合 {@link #resetTo} 实现**只回滚插件路由**：内核路由先注册、记下记号，插件路由后注册；
     * 热加载时回滚到记号处再重新注册，内核路由不受影响。</p>
     */
    public int mark() {
        return routes.size();
    }

    /** 回滚到某个记号，丢弃其后注册的路由。 */
    public void resetTo(int mark) {
        if (mark >= 0 && mark <= routes.size()) {
            routes.subList(mark, routes.size()).clear();
        }
    }
}
